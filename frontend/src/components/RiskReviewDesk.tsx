import { useCallback, useEffect, useState } from 'react'
import { ApiError } from '../api/client'
import { decideReview, getPendingReviews, getReviewHistory, getRiskRetries, recoverRisk, type ReviewHistoryEntry, type RiskAttempt, type RiskRetry, type RiskReview } from '../api/riskReviews'

export default function RiskReviewDesk() {
  const [rows, setRows] = useState<RiskReview[]>([])
  const [selected, setSelected] = useState<RiskReview | null>(null)
  const [history, setHistory] = useState<ReviewHistoryEntry[]>([])
  const [attempts, setAttempts] = useState<RiskAttempt[]>([])
  const [retries, setRetries] = useState<RiskRetry[]>([])
  const [note, setNote] = useState('')
  const [recoveryNote, setRecoveryNote] = useState('')
  const [recoveringId, setRecoveringId] = useState<number | null>(null)
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [forbidden, setForbidden] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')

  const refresh = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      const [pending, retryQueue] = await Promise.all([getPendingReviews(), getRiskRetries()])
      setRows(pending)
      setRetries(retryQueue)
      setForbidden(false)
    } catch (reason) {
      setForbidden(reason instanceof ApiError && reason.status === 403)
      setError(reason instanceof ApiError && reason.status === 403
        ? 'Operator permission is required to view risk reviews.'
        : 'Could not load the review queue.')
    } finally { setLoading(false) }
  }, [])

  useEffect(() => { void refresh() }, [refresh])

  async function openReview(row: RiskReview) {
    setSelected(row)
    setHistory([])
    setAttempts([])
    setError('')
    try {
      const data = await getReviewHistory(row.transactionId)
      setHistory(data.reviews)
      setAttempts(data.attempts)
    }
    catch { setError('Could not load review history.') }
  }

  async function recover(retry: RiskRetry) {
    if (!recoveryNote.trim() || !retry.recoveryAvailable) return
    setRecoveringId(retry.transactionId)
    setError('')
    setNotice('Risk reassessment is running. No funds are moved by this action.')
    try {
      const result = await recoverRisk(retry.transactionId, recoveryNote.trim())
      setNotice(result.riskStatus === 'ASSESSED'
        ? 'Risk reassessment succeeded. The transaction remains pending and no funds moved; the originating request must replay its existing idempotency key.'
        : result.riskStatus === 'PENDING_REVIEW'
          ? 'The new assessment is high risk and requires operator review. Recovery did not move funds.'
          : `Recovery completed with risk status ${result.riskStatus}. No funds moved.`)
      setRecoveryNote('')
      if (selected?.transactionId === retry.transactionId) await openReview(result)
      await refresh()
    } catch (reason) {
      await refresh()
      setError(reason instanceof ApiError && reason.status === 403
        ? 'Your operator session is not authorized to recover risk assessments.'
        : reason instanceof ApiError && reason.status === 409
          ? 'This transaction changed or another operator claimed it. Refreshing the queue.'
          : 'Risk recovery failed closed. The transaction remains pending and no funds moved.')
    } finally { setRecoveringId(null) }
  }

  async function decide(decision: 'APPROVED' | 'REJECTED') {
    if (!selected || !window.confirm(`Confirm ${decision.toLowerCase()} for transaction ${selected.transactionId}?`)) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      await decideReview(selected.transactionId, decision, note.trim())
      setNotice(`Decision recorded: ${decision.toLowerCase()}.`)
      setSelected(null)
      setNote('')
      await refresh()
    } catch (reason) {
      setError(reason instanceof ApiError && reason.status === 403
        ? 'Your operator session is not authorized to record this decision.'
        : 'Could not record the decision. Refresh the queue and try again.')
    } finally { setBusy(false) }
  }

  return <section className="review-desk" aria-labelledby="review-title">
    <div className="review-heading">
      <div><p className="eyebrow">Operator workspace</p><h2 id="review-title">Risk review queue</h2></div>
      <button type="button" className="retry-button" onClick={() => void refresh()} disabled={loading}>Refresh queue</button>
    </div>
    {error && <p role="alert" className="review-message review-error">{error}</p>}
    {notice && <p role="status" className="review-message">{notice}</p>}
    {loading ? <p role="status">Loading pending reviews…</p> : forbidden ? null : <>
      <section className="retry-queue" aria-labelledby="retry-queue-title">
        <h3 id="retry-queue-title">Risk service retries</h3>
        {retries.length === 0 ? <p>No scheduled or exhausted risk retries.</p> : <ul>{retries.map(retry => <li key={retry.transactionId}>
          Transaction #{retry.transactionId}: {retry.riskStatus}, {retry.attempts} attempt(s)
          {retry.nextAttemptAt ? ` · next attempt ${new Date(retry.nextAttemptAt).toLocaleString()}` : ' · no further scheduled attempt'}
          {retry.riskStatus === 'RETRY_EXHAUSTED' ? <>
            {` · manual recoveries ${retry.recoveryAttempts}/3; ${retry.recoveriesRemaining} remaining`}
            <label>Recovery note<input maxLength={500} value={recoveryNote}
              onChange={event => setRecoveryNote(event.target.value)} /></label>
            <button type="button" disabled={!retry.recoveryAvailable || !recoveryNote.trim() || recoveringId !== null}
              onClick={() => void recover(retry)}>
              {recoveringId === retry.transactionId ? 'Reassessing…' : retry.recoveryAvailable ? 'Reassess risk' : 'Recovery limit reached'}
            </button>
          </> : null}
        </li>)}</ul>}
      </section>
      {rows.length === 0
      ? <p className="review-empty">No transactions are waiting for review.</p>
      : <div className="review-layout">
        <div className="review-list" aria-label="Pending reviews">
          {rows.map(row => <button key={row.transactionId} type="button"
            className={`review-row ${selected?.transactionId === row.transactionId ? 'selected' : ''}`}
            onClick={() => void openReview(row)}>
            <span>Transaction #{row.transactionId}</span><strong>{row.riskLevel ?? 'Unrated'} · {row.riskStatus}</strong>
            <small>{row.currency} {row.amount} · {new Date(row.createdAt).toLocaleString()}</small>
          </button>)}
        </div>
        {selected && <article className="review-detail">
          <h3>Transaction #{selected.transactionId}</h3>
          <dl>
            <dt>Status</dt><dd>{selected.financialStatus} / {selected.riskStatus}</dd>
            <dt>Accounts</dt><dd>{selected.senderAccountId} → {selected.receiverAccountId}</dd>
            <dt>Amount</dt><dd>{selected.currency} {selected.amount}</dd>
            <dt>Risk score</dt><dd>{selected.riskScore ?? 'Unavailable'} · {selected.riskLevel ?? 'Unrated'}</dd>
            <dt>Signals</dt><dd><pre>{selected.riskReason ?? 'No risk details supplied.'}</pre></dd>
          </dl>
          <h4>Review history</h4>
          {history.length ? <ul>{history.map(item => <li key={item.reviewId}>
            {item.decision} by operator {item.actorUserId} · {new Date(item.createdAt).toLocaleString()}
            {item.note ? <p>{item.note}</p> : null}
          </li>)}</ul> : <p>No prior decisions recorded.</p>}
          <h4>Risk assessment attempts</h4>
          {attempts.length ? <ul>{attempts.map(item => <li key={item.attemptId}>
            {item.attemptType}: {item.outcome} · {item.latencyMs} ms
            {item.actorUserId !== null ? ` · operator ${item.actorUserId}` : ''} · {new Date(item.createdAt).toLocaleString()}
          </li>)}</ul> : <p>No completed risk attempts recorded.</p>}
          <label>Decision note (required)<textarea required maxLength={500} value={note} onChange={event => setNote(event.target.value)} /></label>
          <div className="review-actions">
            <button type="button" disabled={busy || !note.trim()} onClick={() => void decide('APPROVED')}>Approve</button>
            <button type="button" className="reject" disabled={busy || !note.trim()} onClick={() => void decide('REJECTED')}>Reject</button>
          </div>
        </article>}
      </div>}
    </>}
  </section>
}
