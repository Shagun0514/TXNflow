export class ApiError extends Error {
  constructor(readonly status: number) {
    super(`Request returned HTTP ${status}`)
    this.name = 'ApiError'
  }
}

export function apiUrl(path: string): string {
  const baseUrl = import.meta.env.VITE_API_BASE_URL?.replace(/\/$/, '') ?? ''
  return `${baseUrl}${path}`
}

export async function readJson(response: Response): Promise<unknown> {
  if (!response.ok) throw new ApiError(response.status)
  return response.json() as Promise<unknown>
}

export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}
