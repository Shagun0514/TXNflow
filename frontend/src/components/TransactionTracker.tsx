import { useState, type FormEvent } from 'react'
import { ApiError } from '../api/client'
import { getTransaction, type Transaction } from '../api/transactions'

type ViewState = 'empty' | 'loading' | 'loaded' | 'not-found' | 'unavailable' | 'malformed' | 'error'

function formatAmount(amount: string, currency: string): string {
  const match = amount.match(/^(-?)(\d+)(?:\.(\d+))?$/)
  if (!match) return `${currency} ${amount}`
  const [, sign, integer, fraction = ''] = match
  const groupedInteger = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 0 })
    .format(BigInt(integer))
  return `${currency} ${sign}${groupedInteger}${fraction ? `.${fraction}` : ''}`
}

function getErrorState(error: unknown): Exclude<ViewState, 'empty' | 'loading' | 'loaded'> {
  if (error instanceof ApiError) {
    if (error.status === 404) return 'not-found'
    if (error.status >= 500) return 'unavailable'
    return 'error'
  }
  return error instanceof Error && error.message.includes('invalid') ? 'malformed' : 'unavailable'
}

function messageFor(state: ViewState): string {
  switch (state) {
    case 'not-found': return 'No transaction was found for that ID.'
    case 'unavailable': return 'The transaction service could not be reached. Check the backend connection and try again.'
    case 'malformed': return 'The backend returned transaction data in an unexpected format.'
    case 'error': return 'The transaction lookup could not be completed. Check the transaction ID and try again.'
    default: return ''
  }
}

function TransactionDetails({ transaction }: { transaction: Transaction }) {
  return (
    <dl className="account-details transaction-details" aria-live="polite">
      <div><dt>Transaction ID</dt><dd>{transaction.transactionId}</dd></div>
      <div><dt>Financial status</dt><dd>{transaction.financialStatus}</dd></div>
      <div><dt>Risk status</dt><dd>{transaction.riskStatus}</dd></div>
      <div><dt>Amount</dt><dd>{formatAmount(transaction.amountExact, transaction.currency)}</dd></div>
      <div><dt>Currency</dt><dd>{transaction.currency}</dd></div>
      <div><dt>Created</dt><dd>{new Date(transaction.createdAt).toLocaleString()}</dd></div>
    </dl>
  )
}

export default function TransactionTracker() {
  const [transactionId, setTransactionId] = useState('')
  const [transaction, setTransaction] = useState<Transaction | null>(null)
  const [viewState, setViewState] = useState<ViewState>('empty')
  const [message, setMessage] = useState('')

  async function loadTransaction(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const normalizedId = transactionId.trim()
    if (!/^[1-9]\d*$/.test(normalizedId) || !Number.isSafeInteger(Number(normalizedId))) {
      setTransaction(null)
      setViewState('error')
      setMessage('Enter a positive transaction ID.')
      return
    }

    setTransaction(null)
    setMessage('')
    setViewState('loading')
    try {
      const result = await getTransaction(Number(normalizedId))
      setTransaction(result)
      setViewState('loaded')
    } catch (error) {
      const nextState = getErrorState(error)
      setViewState(nextState)
      setMessage(messageFor(nextState))
    }
  }

  return (
    <section className="account-section transaction-section" aria-labelledby="transaction-title">
      <div className="account-heading">
        <div>
          <p className="eyebrow"><span className="eyebrow-line" /> Read-only status lookup</p>
          <h2 id="transaction-title">Transaction tracker.</h2>
        </div>
        <span className="local-only-tag">Local development only</span>
      </div>
      <p className="account-security-note">
        Transaction lookups do not require end-user authentication. Use only with local development data; this view is not secure for shared or production use.
      </p>

      <form className="account-lookup" onSubmit={loadTransaction}>
        <label htmlFor="transaction-id">Transaction ID</label>
        <input
          id="transaction-id"
          type="text"
          inputMode="numeric"
          autoComplete="off"
          disabled={viewState === 'loading'}
          placeholder="Enter a transaction ID"
          value={transactionId}
          onChange={(event) => setTransactionId(event.target.value)}
          aria-describedby="transaction-hint"
        />
        <button type="submit" disabled={viewState === 'loading'}>
          {viewState === 'loading' ? 'Loading…' : 'Look up transaction'}
        </button>
        <span id="transaction-hint" className="account-hint">Displays status from the local backend.</span>
      </form>

      {viewState === 'empty' && (
        <div className="account-state" role="status">Enter a transaction ID to view its current status.</div>
      )}
      {viewState === 'loading' && (
        <div className="account-state" role="status" aria-live="polite">Loading transaction details…</div>
      )}
      {viewState !== 'empty' && viewState !== 'loading' && viewState !== 'loaded' && (
        <div className="account-state account-state-error" role="alert">{message}</div>
      )}
      {transaction && viewState === 'loaded' && <TransactionDetails transaction={transaction} />}
    </section>
  )
}
