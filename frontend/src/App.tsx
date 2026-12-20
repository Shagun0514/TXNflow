import { useCallback, useEffect, useState } from 'react'
import { getBackendHealth, type BackendHealth } from './api/health'
import AccountOverview from './components/AccountOverview'
import TransactionTracker from './components/TransactionTracker'
import { getCurrentUser, startLogout, type AuthenticatedUser } from './api/auth'
import RiskReviewDesk from './components/RiskReviewDesk'

type ConnectionState = 'checking' | 'online' | 'offline'

function App() {
  const [connection, setConnection] = useState<ConnectionState>('checking')
  const [health, setHealth] = useState<BackendHealth | null>(null)
  const [error, setError] = useState('')
  const [authState, setAuthState] = useState<'checking' | 'anonymous' | 'authenticated' | 'error'>('checking')
  const [currentUser, setCurrentUser] = useState<AuthenticatedUser | null>(null)
  const [authError, setAuthError] = useState(() =>
    new URLSearchParams(window.location.search).get('login') === 'failed'
      ? 'Sign-in failed. Check your account access and try again.'
      : '',
  )

  const checkHealth = useCallback(async () => {
    setConnection('checking')
    setError('')
    try {
      const result = await getBackendHealth()
      setHealth(result)
      setConnection(result.status === 'UP' && result.database === 'UP' ? 'online' : 'offline')
      if (result.status !== 'UP' || result.database !== 'UP') {
        setError('The backend or its database is reporting a problem.')
      }
    } catch (reason) {
      setHealth(null)
      setConnection('offline')
      setError(reason instanceof Error ? reason.message : 'Unable to reach the backend.')
    }
  }, [])

  useEffect(() => {
    void checkHealth()
  }, [checkHealth])

  useEffect(() => {
    let active = true
    void getCurrentUser().then((user) => {
      if (!active) return
      setCurrentUser(user)
      setAuthState(user ? 'authenticated' : 'anonymous')
    }).catch(() => {
      if (!active) return
      setAuthState('error')
      setAuthError('Could not check your sign-in status.')
    })
    return () => { active = false }
  }, [])

  async function logout() {
    setAuthError('')
    try {
      await startLogout()
    } catch {
      setAuthError('Could not sign out. Please try again.')
    }
  }

  const statusLabel = connection === 'checking'
    ? 'Checking'
    : connection === 'online' ? 'Online' : 'Offline'

  return (
    <div className="app-shell">
      <header className="topbar">
        <a className="brand" href="#home" aria-label="TxnFlow home">
          <span className="brand-mark" aria-hidden="true"><span /><span /><span /></span>
          <span>txnflow</span>
        </a>
        <div className="topbar-actions">
          {authState === 'authenticated' && currentUser ? (
            <>
              <span className="signed-in-user">{currentUser.name}</span>
              <button className="auth-button auth-button-secondary" type="button" onClick={() => void logout()}>Log out</button>
            </>
          ) : authState === 'anonymous' ? (
            <a className="auth-button" href="/oauth2/authorization/keycloak">Log in</a>
          ) : authState === 'checking' ? (
            <span className="topbar-note" role="status">Checking sign-in…</span>
          ) : (
            <span className="topbar-note" role="status">Sign-in status unavailable</span>
          )}
          <span className="topbar-note"><span className="topbar-dot" /> Simulator environment</span>
        </div>
      </header>
      {authError && <p className="auth-error" role="alert">{authError}</p>}

      <main id="home">
        <section className="hero" aria-labelledby="page-title">
          <div className="hero-copy">
            <p className="eyebrow"><span className="eyebrow-line" /> Financial systems, made visible</p>
            <h1 id="page-title">Transaction<br /><span>Intelligence.</span></h1>
            <p className="hero-description">
              A focused workspace for exploring transaction signals and the systems behind them.
            </p>
            <a className="text-link" href="#preview">
              Explore the preview <span aria-hidden="true">↓</span>
            </a>
          </div>

          <section className="connection-card" aria-labelledby="connection-title">
            <div className="card-topline">
              <span className="card-label" id="connection-title">Backend connection</span>
              <span className={`status-pill status-${connection}`} role="status" aria-live="polite">
                <span className="status-dot" />{statusLabel}
              </span>
            </div>
            <div className="connection-visual" aria-hidden="true">
              <div className={`signal-orbit orbit-${connection}`}>
                <span className="orbit-ring ring-one" />
                <span className="orbit-ring ring-two" />
                <span className="orbit-core"><span className="core-glyph">T</span></span>
                <span className="orbit-node node-left" />
                <span className="orbit-node node-right" />
                <span className="orbit-node node-bottom" />
              </div>
            </div>
            <div className="connection-details">
              <div>
                <span className="detail-label">API status</span>
                <span className="detail-value">{health?.status ?? '—'}</span>
              </div>
              <div>
                <span className="detail-label">Database</span>
                <span className="detail-value">{health?.database ?? '—'}</span>
              </div>
            </div>
            {error && <p className="connection-error" role="alert">{error}</p>}
            <button className="retry-button" type="button" onClick={() => void checkHealth()} disabled={connection === 'checking'}>
              <span className={connection === 'checking' ? 'retry-icon spinning' : 'retry-icon'} aria-hidden="true">↻</span>
              {connection === 'checking' ? 'Checking connection' : 'Check connection'}
            </button>
            <p className="connection-footnote">Status is checked directly against the TxnFlow health endpoint.</p>
          </section>
        </section>

        <AccountOverview />

        <TransactionTracker />

        {authState === 'authenticated' && currentUser?.operator && <RiskReviewDesk />}

        <section className="preview-section" id="preview" aria-labelledby="preview-title">
          <div className="preview-heading">
            <div>
              <p className="eyebrow"><span className="eyebrow-line" /> What’s available now</p>
              <h2 id="preview-title">A simulator in progress.</h2>
            </div>
            <span className="preview-tag">Development Preview</span>
          </div>
          <div className="preview-panel">
            <div className="preview-icon" aria-hidden="true">
              <svg viewBox="0 0 48 48" fill="none">
                <path d="M8 35.5 18 25l7 6 14-17" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />
                <path d="M29 14h10v10" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />
                <path d="M8 40h32" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
              </svg>
            </div>
            <div className="preview-copy">
              <h3>Built to grow with the signal.</h3>
              <p>Account details are available through a local-only read-only lookup. Transfer workflows are not connected, and no sample financial activity is shown.</p>
            </div>
            <div className="preview-aside" aria-label="Current integration scope">
              <span className="scope-indicator" />
              <span>Health endpoint<br /><strong>Connected surface</strong></span>
            </div>
          </div>
        </section>
      </main>

      <footer className="footer">
        <span>TxnFlow <span className="footer-divider">/</span> Transaction Intelligence</span>
        <span>Local development environment</span>
      </footer>
    </div>
  )
}

export default App
