import { ApiError, apiUrl, isRecord } from './client'

export type RiskReview = {
  transactionId: number
  senderAccountId: number
  receiverAccountId: number
  amount: string
  currency: string
  financialStatus: string
  riskStatus: string
  riskScore: number | null
  riskLevel: string | null
  riskReason: string | null
  createdAt: string
}

export type ReviewHistoryEntry = {
  reviewId: number
  transactionId: number
  reviewer: string
  decision: string
  note: string | null
  actorUserId: number
  createdAt: string
}

export type RiskRetry = {
  transactionId: number
  riskStatus: string
  attempts: number
  recoveryAttempts: number
  recoveriesRemaining: number
  recoveryAvailable: boolean
  nextAttemptAt: string | null
}
export type RiskAttempt = {
  attemptId: number
  transactionId: number
  attemptType: string
  actorUserId: number | null
  outcome: string
  latencyMs: number
  createdAt: string
}

async function requestJson(path: string, init: RequestInit = {}): Promise<unknown> {
  const response = await fetch(apiUrl(path), {
    ...init,
    credentials: 'include',
    headers: { Accept: 'application/json', ...init.headers },
  })
  if (!response.ok) throw new ApiError(response.status)
  return response.json() as Promise<unknown>
}

function parseReview(value: unknown): RiskReview {
  if (!isRecord(value) || !Number.isSafeInteger(value.transactionId) ||
    !Number.isSafeInteger(value.senderAccountId) || !Number.isSafeInteger(value.receiverAccountId) ||
    typeof value.amount !== 'string' || !/^\d+(?:\.\d+)?$/.test(value.amount) ||
    typeof value.currency !== 'string' || typeof value.financialStatus !== 'string' ||
    typeof value.riskStatus !== 'string' ||
    (value.riskScore !== null && typeof value.riskScore !== 'number') ||
    (value.riskLevel !== null && typeof value.riskLevel !== 'string') ||
    (value.riskReason !== null && typeof value.riskReason !== 'string') ||
    typeof value.createdAt !== 'string') throw new Error('Backend returned invalid review data.')
  return value as RiskReview
}

export async function getPendingReviews(): Promise<RiskReview[]> {
  const data = await requestJson('/api/risk/reviews')
  if (!Array.isArray(data)) throw new Error('Backend returned invalid review queue data.')
  return data.map(parseReview)
}

export async function getRiskRetries(): Promise<RiskRetry[]> {
  const data = await requestJson('/api/risk/reviews/retries')
  if (!Array.isArray(data)) throw new Error('Backend returned invalid retry queue data.')
  return data.map(value => {
    if (!isRecord(value) || !Number.isSafeInteger(value.transactionId) ||
      typeof value.riskStatus !== 'string' || !Number.isSafeInteger(value.attempts) ||
      !Number.isSafeInteger(value.recoveryAttempts) || !Number.isSafeInteger(value.recoveriesRemaining) ||
      typeof value.recoveryAvailable !== 'boolean' ||
      (value.nextAttemptAt !== null && typeof value.nextAttemptAt !== 'string')) {
      throw new Error('Backend returned invalid retry state.')
    }
    return value as RiskRetry
  })
}

export async function getReviewHistory(id: number): Promise<{ reviews: ReviewHistoryEntry[]; attempts: RiskAttempt[] }> {
  const data = await requestJson(`/api/risk/reviews/${id}/history`)
  if (!isRecord(data) || !Array.isArray(data.reviews) || !Array.isArray(data.attempts)) {
    throw new Error('Backend returned invalid review history.')
  }
  return { reviews: data.reviews as ReviewHistoryEntry[], attempts: data.attempts as RiskAttempt[] }
}

async function postOperatorAction(path: string, body: object): Promise<unknown> {
  const csrfResponse = await fetch(apiUrl('/api/auth/csrf'), {
    credentials: 'include', headers: { Accept: 'application/json' },
  })
  if (!csrfResponse.ok) throw new ApiError(csrfResponse.status)
  const csrfBody: unknown = await csrfResponse.json()
  if (!isRecord(csrfBody) || typeof csrfBody.headerName !== 'string' || typeof csrfBody.token !== 'string') {
    throw new Error('Backend returned invalid CSRF data.')
  }
  return requestJson(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', [csrfBody.headerName]: csrfBody.token },
    body: JSON.stringify(body),
  })
}

export async function decideReview(id: number, decision: 'APPROVED' | 'REJECTED', note: string): Promise<void> {
  await postOperatorAction(`/api/risk/reviews/${id}/decision`, { decision, note })
}

export async function recoverRisk(id: number, note: string): Promise<RiskReview> {
  return parseReview(await postOperatorAction(`/api/risk/reviews/${id}/recover`, { note }))
}
