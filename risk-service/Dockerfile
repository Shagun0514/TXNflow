FROM python:3.14-slim

ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
RUN apt-get update && apt-get install -y --no-install-recommends libgomp1 \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY risk-service/requirements.txt ./requirements.txt
RUN python -m pip install --no-cache-dir -r requirements.txt
COPY risk-service/app ./app
COPY ml/artifacts/xgboost-risk-baseline.json /model/xgboost-risk-baseline.json
COPY ml/reports/baseline-evaluation.json /model/baseline-evaluation.json
ENV TXNFLOW_MODEL_PATH=/model/xgboost-risk-baseline.json \
    TXNFLOW_MODEL_REPORT_PATH=/model/baseline-evaluation.json
EXPOSE 8000
HEALTHCHECK --interval=10s --timeout=3s --start-period=20s --retries=5 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/health', timeout=2)"
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
