import { ApiError, apiUrl, isRecord } from './client'

export type AuthenticatedUser = { userId: number; name: string; operator: boolean }

export async function getCurrentUser(): Promise<AuthenticatedUser | null> {
  const response = await fetch(apiUrl('/api/auth'), {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  })
  if (response.status === 401) return null
  if (!response.ok) throw new ApiError(response.status)
  const body: unknown = await response.json()
  if (
    !isRecord(body) || !Number.isSafeInteger(body.userId) ||
    typeof body.name !== 'string' || body.name.trim().length === 0 ||
    typeof body.operator !== 'boolean'
  ) throw new Error('Backend returned invalid authentication data.')
  return { userId: body.userId as number, name: body.name, operator: body.operator }
}

export async function startLogout(): Promise<void> {
  const response = await fetch(apiUrl('/api/auth/csrf'), {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  })
  if (!response.ok) throw new ApiError(response.status)
  const body: unknown = await response.json()
  if (!isRecord(body) || typeof body.token !== 'string' || typeof body.headerName !== 'string') {
    throw new Error('Backend returned invalid CSRF data.')
  }

  // Use a top-level form navigation so Spring's OIDC logout redirect to Keycloak
  // is handled by the browser rather than a cross-origin fetch.
  const form = document.createElement('form')
  form.method = 'post'
  form.action = apiUrl('/logout')
  const csrf = document.createElement('input')
  csrf.type = 'hidden'
  csrf.name = '_csrf'
  csrf.value = body.token
  form.append(csrf)
  document.body.append(form)
  form.submit()
}
