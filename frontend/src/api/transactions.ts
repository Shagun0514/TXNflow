import { ApiError, apiUrl, isRecord } from './client'

export type Transaction = {
  transactionId: number
  senderAccountId: number
  receiverAccountId: number
  amount: number
  amountExact: string
  currency: string
  financialStatus: string
  riskStatus: string
  riskScore: number | null
  riskLevel: string | null
  riskReason: string | null
  createdAt: string
}

export async function getTransaction(transactionId: number): Promise<Transaction> {
  const response = await fetch(apiUrl(`/api/transactions/${transactionId}`), {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  })
  if (!response.ok) throw new ApiError(response.status)

  const raw = await response.text()
  let body: unknown
  try {
    body = JSON.parse(raw) as unknown
  } catch {
    throw new Error('Backend returned invalid transaction data.')
  }

  const amountToken = raw.match(/"amount"\s*:\s*(-?(?:0|[1-9]\d*)(?:\.\d+)?)/)?.[1]
  if (
    !isRecord(body) ||
    !Number.isSafeInteger(body.transactionId) || body.transactionId !== transactionId ||
    !Number.isSafeInteger(body.senderAccountId) ||
    !Number.isSafeInteger(body.receiverAccountId) ||
    typeof body.amount !== 'number' || !Number.isFinite(body.amount) || body.amount <= 0 ||
    !amountToken ||
    typeof body.currency !== 'string' || !/^[A-Z]{3}$/.test(body.currency) ||
    typeof body.financialStatus !== 'string' || body.financialStatus.length === 0 ||
    typeof body.riskStatus !== 'string' || body.riskStatus.length === 0 ||
    !('riskScore' in body) ||
    (body.riskScore !== null && (typeof body.riskScore !== 'number' || !Number.isFinite(body.riskScore))) ||
    !('riskLevel' in body) ||
    (body.riskLevel !== null && typeof body.riskLevel !== 'string') ||
    !('riskReason' in body) ||
    (body.riskReason !== null && typeof body.riskReason !== 'string') ||
    typeof body.createdAt !== 'string' || !Number.isFinite(Date.parse(body.createdAt))
  ) {
    throw new Error('Backend returned invalid transaction data.')
  }

  return {
    transactionId: body.transactionId as number,
    senderAccountId: body.senderAccountId as number,
    receiverAccountId: body.receiverAccountId as number,
    amount: body.amount,
    amountExact: amountToken,
    currency: body.currency,
    financialStatus: body.financialStatus,
    riskStatus: body.riskStatus,
    riskScore: body.riskScore as number | null,
    riskLevel: body.riskLevel as string | null,
    riskReason: body.riskReason as string | null,
    createdAt: body.createdAt,
  }
}
