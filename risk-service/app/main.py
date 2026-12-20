"""Versioned FastAPI risk scorer. It has no database or financial write access."""

from __future__ import annotations

import os
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from app.model import ArtifactLoadError, LoadedModel, load_model_artifacts, score_features
from app.schemas import RiskScoreRequest, RiskScoreResponse, SCHEMA_VERSION


def _thresholds() -> tuple[float, float]:
    medium = float(os.environ.get("TXNFLOW_RISK_MEDIUM_THRESHOLD", "0.55"))
    high = float(os.environ.get("TXNFLOW_RISK_HIGH_THRESHOLD", "0.90"))
    if not (0 <= medium < high <= 1):
        raise ValueError("Risk thresholds must satisfy 0 <= medium < high <= 1")
    return medium, high


def create_app(model_path: Path | None = None, report_path: Path | None = None,
               thresholds: tuple[float, float] | None = None) -> FastAPI:
    repo_root = Path(__file__).resolve().parents[2]
    artifact_path = model_path or Path(os.environ.get(
        "TXNFLOW_MODEL_PATH", str(repo_root / "ml/artifacts/xgboost-risk-baseline.json")))
    metadata_path = report_path or Path(os.environ.get(
        "TXNFLOW_MODEL_REPORT_PATH", str(repo_root / "ml/reports/baseline-evaluation.json")))
    configured_thresholds = thresholds or _thresholds()
    if not (0 <= configured_thresholds[0] < configured_thresholds[1] <= 1):
        raise ValueError("Risk thresholds must satisfy 0 <= medium < high <= 1")

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        try:
            app.state.loaded_model = load_model_artifacts(artifact_path, metadata_path)
        except ArtifactLoadError as exc:
            raise RuntimeError("Risk model readiness failed") from exc
        yield

    application = FastAPI(title="TxnFlow Risk Scoring API", version="1.0.0", lifespan=lifespan)

    @application.exception_handler(RequestValidationError)
    async def validation_error(request: Request, exc: RequestValidationError):
        # Exclude raw input/context: besides avoiding accidental echo of caller data,
        # NaN and Infinity are not valid JSON response values.
        errors = [{"loc": list(error.get("loc", ())), "type": error.get("type", "invalid"),
                   "msg": error.get("msg", "Invalid request")} for error in exc.errors()]
        return JSONResponse(status_code=422, content={"detail": errors})

    @application.get("/health")
    def health(request: Request):
        loaded: LoadedModel | None = getattr(request.app.state, "loaded_model", None)
        if loaded is None:
            raise HTTPException(status_code=503, detail="Risk model is not ready")
        return {"status": "UP", "ready": True, "modelVersion": loaded.model_version}

    @application.post("/api/v1/risk/score", response_model=RiskScoreResponse, response_model_by_alias=True)
    def score(body: RiskScoreRequest, request: Request) -> RiskScoreResponse:
        loaded: LoadedModel = request.app.state.loaded_model
        features = body.features.model_dump()
        try:
            value = score_features(loaded, features)
        except Exception as exc:
            raise HTTPException(status_code=503, detail="Risk model inference unavailable") from exc
        medium, high = configured_thresholds
        if value >= high:
            level, decision = "HIGH", "REVIEW"
        elif value >= medium:
            level, decision = "MEDIUM", "PROCEED"
        else:
            level, decision = "LOW", "PROCEED"
        return RiskScoreResponse(
            schemaVersion=SCHEMA_VERSION,
            assessmentStatus="ASSESSED",
            modelScore=value,
            riskLevel=level,
            policyDecision=decision,
            modelVersion=loaded.model_version,
            signals=["xgboost_binary_classifier"],
            scoreInterpretation="UNCALIBRATED_MODEL_SCORE",
        )

    return application


app = create_app()
