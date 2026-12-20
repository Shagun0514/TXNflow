import { useState, type FormEvent } from 'react'
import { getAccount, getUserName, type Account } from '../api/accounts'
import { ApiError } from '../api/client'

type ViewState = 'empty' | 'loading' | 'loaded' | 'not-found' | 'unavailable' | 'malformed' | 'error'

function formatBalance(exactBalance: string, currency: string): string {
  const match = exactBalance.match(/^(-?)(\d+)(?:\.(\d+))?$/)
  if (!match) return `${currency} ${exactBalance}`
  const [, sign, integer, fraction = ''] = match
  const groupedInteger = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 0 })
    .format(BigInt(integer))
  return `${currency} ${sign}${groupedInteger}${fraction ? `.${fraction}` : ''}`
}

function errorState(error: unknown): Exclude<ViewState, 'empty' | 'loading' | 'loaded'> {
  if (error instanceof ApiError) {
    if (error.status === 404) return 'not-found'
    if (error.status >= 500) return 'unavailable'
    return 'error'
  }
  return error instanceof Error && error.message.includes('invalid') ? 'malformed' : 'unavailable'
}

function stateMessage(state: ViewState): string {
  switch (state) {
    case 'not-found': return 'No account was found for that ID.'
    case 'unavailable': return 'The account service could not be reached. Check the backend connection and try again.'
    case 'malformed': return 'The backend returned account data in an unexpected format.'
    case 'error': return 'The account request could not be completed. Check the account ID and try again.'
    default: return ''
  }
}

export default function AccountOverview() {
  const [accountId, setAccountId] = useState('')
  const [account, setAccount] = useState<Account | null>(null)
  const [holderName, setHolderName] = useState('')
  const [holderUnavailable, setHolderUnavailable] = useState(false)
  const [viewState, setViewState] = useState<ViewState>('empty')
  const [message, setMessage] = useState('')

  async function loadAccount(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const normalizedId = accountId.trim()
    if (!/^[1-9]\d*$/.test(normalizedId) || !Number.isSafeInteger(Number(normalizedId))) {
      setAccount(null)
      setViewState('error')
      setMessage('Enter a positive account ID.')
      return
    }

    setAccount(null)
    setHolderName('')
    setHolderUnavailable(false)
    setMessage('')
    setViewState('loading')
    try {
      const result = await getAccount(Number(normalizedId))
      setAccount(result)
      try {
        setHolderName(await getUserName(result.userId))
      } catch {
        setHolderUnavailable(true)
      }
      setViewState('loaded')
    } catch (error) {
      setViewState(errorState(error))
      setMessage(stateMessage(errorState(error)))
    }
  }

  return (
    <section className="account-section" aria-labelledby="account-title">
      <div className="account-heading">
        <div>
          <p className="eyebrow"><span className="eyebrow-line" /> Read-only account data</p>
          <h2 id="account-title">Account overview.</h2>
        </div>
        <span className="local-only-tag">Local development only</span>
      </div>
      <p className="account-security-note">
        These backend endpoints do not require end-user authentication. Use only with local development data; this view is not secure for shared or production use.
      </p>

      <form className="account-lookup" onSubmit={loadAccount}>
        <label htmlFor="account-id">Account ID</label>
        <input
          id="account-id"
          type="text"
          inputMode="numeric"
          autoComplete="off"
          disabled={viewState === 'loading'}
          placeholder="Enter an account ID"
          value={accountId}
          onChange={(event) => setAccountId(event.target.value)}
          aria-describedby="account-hint"
        />
        <button type="submit" disabled={viewState === 'loading'}>
          {viewState === 'loading' ? 'Loading…' : 'Load account'}
        </button>
        <span id="account-hint" className="account-hint">Looks up one account from the local backend.</span>
      </form>

      {viewState === 'empty' && (
        <div className="account-state" role="status">Enter an account ID to view its current details.</div>
      )}
      {viewState === 'loading' && (
        <div className="account-state" role="status" aria-live="polite">Loading account details…</div>
      )}
      {viewState !== 'empty' && viewState !== 'loading' && viewState !== 'loaded' && (
        <div className="account-state account-state-error" role="alert">{message || stateMessage(viewState)}</div>
      )}
      {account && viewState === 'loaded' && (
        <dl className="account-details" aria-live="polite">
          <div><dt>Account ID</dt><dd>{account.accountId}</dd></div>
          <div><dt>Holder</dt><dd>{holderName || (holderUnavailable ? 'Name unavailable' : 'Loading…')}</dd></div>
          <div><dt>Currency</dt><dd>{account.currency}</dd></div>
          <div><dt>Balance</dt><dd>{formatBalance(account.exactBalance, account.currency)}</dd></div>
          <div><dt>Status</dt><dd><span className="account-status">{account.status}</span></dd></div>
        </dl>
      )}
    </section>
  )
}
