export type Account = {
  accountId: number
  userId: number
  balance: number
  currency: string
  status: string
  version: number
  createdAt: string
  exactBalance: string
}

import { ApiError, apiUrl, isRecord, readJson } from './client'

export async function getAccount(accountId: number): Promise<Account> {
  const response = await fetch(apiUrl(`/api/accounts/${accountId}`), {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  })
  if (!response.ok) throw new ApiError(response.status)

  const raw = await response.text()
  let body: unknown
  try {
    body = JSON.parse(raw) as unknown
  } catch {
    throw new Error('Backend returned invalid account data.')
  }

  const balanceToken = raw.match(/"balance"\s*:\s*(-?(?:0|[1-9]\d*)(?:\.\d+)?)/)?.[1]
  if (
    !isRecord(body) ||
    !Number.isSafeInteger(body.accountId) || body.accountId !== accountId ||
    !Number.isSafeInteger(body.userId) ||
    typeof body.balance !== 'number' || !Number.isFinite(body.balance) ||
    !balanceToken ||
    !Number.isSafeInteger(body.version) ||
    typeof body.currency !== 'string' || !/^[A-Z]{3}$/.test(body.currency) ||
    typeof body.status !== 'string' || body.status.length === 0 ||
    typeof body.createdAt !== 'string' || !Number.isFinite(Date.parse(body.createdAt))
  ) {
    throw new Error('Backend returned invalid account data.')
  }

  return {
    accountId: body.accountId as number,
    userId: body.userId as number,
    balance: body.balance,
    currency: body.currency,
    status: body.status,
    version: body.version as number,
    createdAt: body.createdAt,
    exactBalance: balanceToken,
  }
}

export async function getUserName(userId: number): Promise<string> {
  const response = await fetch(apiUrl(`/api/users/${userId}`), {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  })
  const body = await readJson(response)
  if (
    !isRecord(body) ||
    !Number.isSafeInteger(body.userId) || body.userId !== userId ||
    typeof body.name !== 'string' || body.name.trim().length === 0 ||
    typeof body.email !== 'string' ||
    typeof body.createdAt !== 'string' || !Number.isFinite(Date.parse(body.createdAt))
  ) {
    throw new Error('Backend returned invalid holder data.')
  }
  return body.name
}
