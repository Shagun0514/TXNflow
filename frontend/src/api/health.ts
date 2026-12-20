export type BackendHealth = {
  status: 'UP' | 'DOWN'
  database: 'UP' | 'DOWN'
}

export async function getBackendHealth(): Promise<BackendHealth> {
  const baseUrl = import.meta.env.VITE_API_BASE_URL?.replace(/\/$/, '') ?? ''
  const response = await fetch(`${baseUrl}/api/health`, {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  })

  if (!response.ok) {
    throw new Error(`Health check returned HTTP ${response.status}`)
  }

  const body: unknown = await response.json()
  if (
    typeof body !== 'object' ||
    body === null ||
    !('status' in body) ||
    !('database' in body) ||
    (body.status !== 'UP' && body.status !== 'DOWN') ||
    (body.database !== 'UP' && body.database !== 'DOWN')
  ) {
    throw new Error('Health check returned an unexpected response')
  }

  return { status: body.status, database: body.database }
}
