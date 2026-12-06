import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react'
import { accountsApi } from '../../api/accounts'
import { ApiError } from '../../api/client'
import { domainsApi } from '../../api/domains'
import type { AdminAccount, CreateAccountRequest, Domain } from '../../api/types'
import { useAuth } from '../../app/useAuth'
import { AppButton, EmptyState, ErrorState, LoadingState, PageHeader, StatusBadge } from '../../components/app/AppUI'
import { useRemoteData } from '../../hooks/useRemoteData'
import {
  ACCOUNT_FIELD_INPUT_IDS,
  errorSummary,
  firstInvalidField,
  validateAccountForm,
  type AccountFormErrors,
  type AccountFormField,
  type AccountFormValues,
} from './accountFormValidation'

const allRoles = ['SUPER_ADMIN', 'CORE_MEMBER', 'DOMAIN_LEAD', 'STUDENT']

export default function AccountsPage() {
  const { user } = useAuth()
  const isSuperAdmin = Boolean(user?.roles.includes('SUPER_ADMIN'))
  const [search, setSearch] = useState('')
  const [createOpen, setCreateOpen] = useState(false)
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState<{ text: string; error?: boolean } | null>(null)
  const loadAccounts = useCallback((signal: AbortSignal) => accountsApi.list(search.trim(), signal), [search])
  const loadDomains = useCallback((signal: AbortSignal) => domainsApi.list(signal), [])
  const accounts = useRemoteData(`admin-accounts-${search}`, loadAccounts)
  const domains = useRemoteData('admin-accounts-domains', loadDomains)

  async function runAction(action: () => Promise<unknown>, message: string): Promise<boolean> {
    setBusy(true); setNotice(null)
    try { await action(); setNotice({ text: message }); accounts.reload(); return true }
    catch (cause) { setNotice({ text: cause instanceof Error ? cause.message : 'The account action could not be completed.', error: true }); return false }
    finally { setBusy(false) }
  }

  async function create(request: CreateAccountRequest) {
    const createdWithPassword = Boolean(request.password)
    setBusy(true); setNotice(null)
    try {
      await accountsApi.create(request)
      setNotice({
        text: createdWithPassword
          ? 'Account created. The member can now sign in with the supplied initial password.'
          : 'Account created. A password setup link was sent to the verified account email.',
      })
      accounts.reload()
      setCreateOpen(false)
    } finally { setBusy(false) }
  }

  return <div className="app-page">
    <PageHeader eyebrow="ADMINISTRATION / ACCOUNTS" title="Account management" description={isSuperAdmin ? 'Manage member accounts, roles, domain-lead assignments, student domains, and password setup.' : 'Manage student accounts only. Privileged roles and domain assignments are restricted to Super Admins.'} actions={<AppButton onClick={() => setCreateOpen((open) => !open)}>{createOpen ? 'Close form' : 'Create account'}</AppButton>} />
    {notice && <p className={`app-notice ${notice.error ? 'error' : 'success'}`} role={notice.error ? 'alert' : 'status'}>{notice.text}</p>}
    {!domains.data && domains.loading && <LoadingState label="Loading domains" />}
    {domains.error && <ErrorState error={domains.error} onRetry={domains.reload} />}
    {createOpen && domains.data && <CreateAccountForm isSuperAdmin={isSuperAdmin} domains={domains.data} busy={busy} onCancel={() => setCreateOpen(false)} onCreate={create} />}
    <section className="app-content-section">
      <div className="app-toolbar"><label className="app-field app-search-field"><span>Search accounts</span><input type="search" value={search} onChange={(event) => setSearch(event.target.value)} placeholder="Name, email, or system ID" /></label></div>
      {accounts.loading && <LoadingState label="Loading accounts" />}
      {accounts.error && <ErrorState error={accounts.error} onRetry={accounts.reload} />}
      {accounts.data && (accounts.data.length ? <div className="app-grid-2">{accounts.data.map((account) => <AccountCard key={account.id} account={account} domains={domains.data || []} isSuperAdmin={isSuperAdmin} busy={busy} onAction={runAction} onDeleted={(deleted) => { setNotice({ text: `${deleted.name} (${deleted.email}) was deleted. Access was revoked and historical records were retained.` }); accounts.reload() }} />)}</div> : <EmptyState title="No accounts found">No accounts match this search.</EmptyState>)}
    </section>
  </div>
}

export function CreateAccountForm({ isSuperAdmin, domains, busy, onCancel, onCreate }: { isSuperAdmin: boolean; domains: Domain[]; busy: boolean; onCancel: () => void; onCreate: (request: CreateAccountRequest) => Promise<void> }) {
  const [email, setEmail] = useState('')
  const [name, setName] = useState('')
  const [program, setProgram] = useState('TECHNICAL')
  const [roles, setRoles] = useState<string[]>(['STUDENT'])
  const [domainIds, setDomainIds] = useState<number[]>([])
  const [studentDomainIds, setStudentDomainIds] = useState<number[]>([])
  const [password, setPassword] = useState('')
  const [confirmPassword, setConfirmPassword] = useState('')
  const [showPassword, setShowPassword] = useState(false)
  const [showConfirm, setShowConfirm] = useState(false)
  const [fieldErrors, setFieldErrors] = useState<AccountFormErrors>({})
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const requiresDomains = roles.includes('DOMAIN_LEAD')
  const requiresStudentDomains = isSuperAdmin && roles.includes('STUDENT')
  const values: AccountFormValues = {
    name, email, roles, password, confirmPassword,
    requiresInitialPassword: isSuperAdmin, requiresDomains, domainIds,
  }
  const disabled = busy || submitting

  function clearFieldError(field: AccountFormField) {
    if (!(field in fieldErrors)) return
    const rest = { ...fieldErrors }
    delete rest[field]
    setFieldErrors(rest)
    if (Object.keys(rest).length === 0) setError(null)
  }

  function validateField(field: AccountFormField) {
    const message = validateAccountForm(values)[field]
    const next = { ...fieldErrors }
    if (message) next[field] = message
    else delete next[field]
    setFieldErrors(next)
    if (Object.keys(next).length === 0) setError(null)
  }

  function toggleRole(role: string, checked: boolean) {
    const next = checked ? [...roles, role] : roles.filter((item) => item !== role)
    setRoles(next)
    if (!next.includes('DOMAIN_LEAD')) clearFieldError('domains')
    else clearFieldError('roles')
  }

  function toggleDomain(domainId: number, checked: boolean) {
    const next = checked ? [...domainIds, domainId] : domainIds.filter((id) => id !== domainId)
    setDomainIds(next)
    if (next.length > 0) clearFieldError('domains')
  }

  function toggleStudentDomain(domainId: number, checked: boolean) {
    setStudentDomainIds((current) => checked ? [...current, domainId] : current.filter((id) => id !== domainId))
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (submitting) return
    setError(null)
    const errors = validateAccountForm(values)
    setFieldErrors(errors)
    const first = firstInvalidField(errors)
    if (first) {
      setError(errorSummary(errors))
      const element = document.getElementById(ACCOUNT_FIELD_INPUT_IDS[first])
      element?.focus()
      element?.scrollIntoView?.({ block: 'center' })
      return
    }
    const request: CreateAccountRequest = {
      email: email.trim(), name: name.trim(), program, roles: isSuperAdmin ? roles : ['STUDENT'], domainIds: requiresDomains ? domainIds : [], studentDomainIds: requiresStudentDomains ? studentDomainIds : [],
    }
    if (isSuperAdmin) request.password = password
    setSubmitting(true)
    try {
      await onCreate(request)
    } catch (cause) {
      setFieldErrors(serverFieldErrors(cause))
      setError(cause instanceof Error ? cause.message : 'The account could not be created.')
    } finally {
      setSubmitting(false)
    }
  }

  const passwordInputType = showPassword ? 'text' : 'password'
  return <section className="app-card app-content-section create-account-form">
    <h2>Create account</h2>
    <p className="app-muted-copy">The system assigns a unique account ID.{isSuperAdmin ? ' The member signs in with the initial password you set here.' : ' The account receives a single-use password setup link by email; no temporary password is shown here.'}</p>
    <form className="app-form" onSubmit={(event) => void submit(event)} noValidate>
      <fieldset className="app-fieldset span-2">
        <legend>Account details</legend>
        <div className="app-field">
          <label htmlFor="account-name">Full name</label>
          <input id="account-name" maxLength={100} autoComplete="off" value={name} onChange={(event) => { setName(event.target.value); clearFieldError('name') }} onBlur={() => validateField('name')} aria-invalid={Boolean(fieldErrors.name)} aria-describedby={fieldErrors.name ? 'account-name-error' : undefined} />
          {fieldErrors.name && <p className="app-field-error" id="account-name-error" role="alert">{fieldErrors.name}</p>}
        </div>
        <div className="app-field">
          <label htmlFor="account-email">Email address</label>
          <input id="account-email" type="email" maxLength={255} autoComplete="off" value={email} onChange={(event) => { setEmail(event.target.value); clearFieldError('email') }} onBlur={() => validateField('email')} aria-invalid={Boolean(fieldErrors.email)} aria-describedby={fieldErrors.email ? 'account-email-error' : 'account-email-help'} />
          {fieldErrors.email ? <p className="app-field-error" id="account-email-error" role="alert">{fieldErrors.email}</p> : <small id="account-email-help">Members sign in with this email address.</small>}
        </div>
        <div className="app-field"><label htmlFor="account-program">Program</label><select id="account-program" value={program} onChange={(event) => setProgram(event.target.value)}><option value="TECHNICAL">Technical</option><option value="FOUNDATION">Foundation</option></select></div>
      </fieldset>

      {isSuperAdmin && <fieldset className="app-fieldset span-2">
        <legend>Initial password</legend>
        <div className="app-field account-password-field">
          <label htmlFor="account-password">Initial password</label>
          <div className="app-password-input">
            <input id="account-password" type={passwordInputType} minLength={12} maxLength={128} autoComplete="new-password" value={password} onChange={(event) => { setPassword(event.target.value); clearFieldError('password'); if (confirmPassword) clearFieldError('confirm') }} onBlur={() => validateField('password')} aria-invalid={Boolean(fieldErrors.password)} aria-describedby={fieldErrors.password ? 'account-password-error' : 'account-password-help'} />
            <button type="button" className="app-button secondary app-password-toggle" onClick={() => setShowPassword((value) => !value)} aria-label={showPassword ? 'Hide password' : 'Show password'} aria-pressed={showPassword}>{showPassword ? 'Hide' : 'Show'}</button>
          </div>
          {fieldErrors.password ? <p className="app-field-error" id="account-password-error" role="alert">{fieldErrors.password}</p> : <small id="account-password-help">Minimum 12 characters. Stored as a secure hash; the plaintext value is never stored, logged, or displayed.</small>}
        </div>
        <div className="app-field account-password-field">
          <label htmlFor="account-confirm-password">Confirm password</label>
          <div className="app-password-input">
            <input id="account-confirm-password" type={showConfirm ? 'text' : 'password'} maxLength={128} autoComplete="new-password" value={confirmPassword} onChange={(event) => { setConfirmPassword(event.target.value); clearFieldError('confirm') }} onBlur={() => validateField('confirm')} aria-invalid={Boolean(fieldErrors.confirm)} aria-describedby={fieldErrors.confirm ? 'account-confirm-error' : undefined} />
            <button type="button" className="app-button secondary app-password-toggle" onClick={() => setShowConfirm((value) => !value)} aria-label={showConfirm ? 'Hide password confirmation' : 'Show password confirmation'} aria-pressed={showConfirm}>{showConfirm ? 'Hide' : 'Show'}</button>
          </div>
          {fieldErrors.confirm && <p className="app-field-error" id="account-confirm-error" role="alert">{fieldErrors.confirm}</p>}
        </div>
      </fieldset>}

      <fieldset className="app-fieldset span-2">
        <legend>Roles{requiresDomains || requiresStudentDomains ? ' and domains' : ''}</legend>
        <div className="app-field span-2">
          <span className="app-field-label">Roles</span>
          {isSuperAdmin ? <div className="account-role-options" id="account-roles" role="group" aria-label="Roles" tabIndex={-1} aria-invalid={Boolean(fieldErrors.roles)}>{allRoles.map((role) => <label key={role}><input type="checkbox" checked={roles.includes(role)} onChange={(event) => toggleRole(role, event.target.checked)} />{role.replaceAll('_', ' ')}</label>)}</div> : <p className="app-muted-copy" aria-label="Assigned role">STUDENT (Core Members can create student accounts only)</p>}
          {fieldErrors.roles && <p className="app-field-error" role="alert">{fieldErrors.roles}</p>}
        </div>
        {requiresDomains && <div className="app-field span-2">
          <span className="app-field-label" id="account-domains-label">Domain Lead domains</span>
          <div className="account-choice-options" id="account-domains" role="group" aria-labelledby="account-domains-label" tabIndex={-1} aria-invalid={Boolean(fieldErrors.domains)}>
            {domains.map((domain) => <label key={domain.id}><input type="checkbox" checked={domainIds.includes(domain.id)} onChange={(event) => toggleDomain(domain.id, event.target.checked)} />{domain.name}</label>)}
          </div>
          {fieldErrors.domains && <p className="app-field-error" role="alert">{fieldErrors.domains}</p>}
          <small>Choose every domain this lead manages. Their task creation is limited to these domains.</small>
        </div>}
        {requiresStudentDomains && <div className="app-field span-2">
          <span className="app-field-label" id="account-student-domains-label">Student Domains</span>
          <div className="account-choice-options" id="account-student-domains" role="group" aria-labelledby="account-student-domains-label">
            {domains.filter((domain) => domain.studentAssignable).map((domain) => <label key={domain.id}><input type="checkbox" checked={studentDomainIds.includes(domain.id)} onChange={(event) => toggleStudentDomain(domain.id, event.target.checked)} />{domain.name}</label>)}
          </div>
          <small>{studentDomainIds.length ? `Selected: ${domains.filter((domain) => studentDomainIds.includes(domain.id)).map((domain) => domain.name).join(', ')}` : 'Optional: categorise the student by technical interest. Student domains grant no Domain Lead permissions.'}</small>
        </div>}
      </fieldset>

      {error && <p className="app-notice error span-2" role="alert">{error}</p>}
      <div className="app-form-actions"><AppButton type="submit" disabled={disabled}>{disabled ? 'Creating…' : 'Create account'}</AppButton><AppButton type="button" variant="secondary" onClick={onCancel}>Cancel</AppButton></div>
    </form>
  </section>
}

function serverFieldErrors(cause: unknown): AccountFormErrors {
  if (!(cause instanceof ApiError) || !cause.fieldErrors) return {}
  const mapping: Record<string, AccountFormField> = {
    name: 'name', email: 'email', roles: 'roles', password: 'password', domainIds: 'domains',
  }
  const errors: AccountFormErrors = {}
  for (const [field, message] of Object.entries(cause.fieldErrors)) {
    const target = mapping[field]
    if (target) errors[target] = message
  }
  return errors
}

export function AccountCard({ account, domains, isSuperAdmin, busy, onAction, onDeleted }: { account: AdminAccount; domains: Domain[]; isSuperAdmin: boolean; busy: boolean; onAction: (action: () => Promise<unknown>, message: string) => Promise<boolean>; onDeleted?: (account: AdminAccount) => void }) {
  const [editing, setEditing] = useState(false)
  const [name, setName] = useState(account.name)
  const [email, setEmail] = useState(account.email)
  const [program, setProgram] = useState(account.program)
  const [roles, setRoles] = useState(account.roles)
  const [domainId, setDomainId] = useState('')
  const [studentDomainIds, setStudentDomainIds] = useState(account.studentDomainIds)
  const [error, setError] = useState<string | null>(null)
  const [deleteOpen, setDeleteOpen] = useState(false)
  const [deleteConfirmation, setDeleteConfirmation] = useState('')
  const [deleteBusy, setDeleteBusy] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  const domainNames = useMemo(() => account.domainIds.map((id) => domains.find((domain) => domain.id === id)?.name || `Domain ${id}`), [account.domainIds, domains])
  const studentDomainNames = useMemo(() => account.studentDomainIds.map((id) => domains.find((domain) => domain.id === id)?.name || `Domain ${id}`), [account.studentDomainIds, domains])
  const studentDomainOptions = useMemo(() => domains.filter((domain) => domain.studentAssignable), [domains])
  const isStudentOnly = account.roles.length === 1 && account.roles[0] === 'STUDENT'

  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect -- pre-existing behaviour: resync role checkboxes when the account row is reloaded
    setRoles(account.roles)
  }, [account.roles])

  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect -- resync student domain checkboxes when the account row is reloaded
    setStudentDomainIds(account.studentDomainIds)
  }, [account.studentDomainIds])

  const rolesUnchanged = [...roles].sort().join('|') === [...account.roles].sort().join('|')
  const studentDomainsUnchanged = [...studentDomainIds].sort().join('|') === [...account.studentDomainIds].sort().join('|')

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault(); setError(null)
    try {
      if (await onAction(() => accountsApi.update(account.id, { name: name.trim(), email: email.trim(), program }), 'Account details updated.')) setEditing(false)
    } catch (cause) { setError(cause instanceof Error ? cause.message : 'Account details could not be saved.') }
  }

  async function saveRoles() {
    setError(null)
    try { await onAction(() => accountsApi.setRoles(account.id, roles), 'Account roles updated.') }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Account roles could not be updated.') }
  }

  async function saveStudentDomains() {
    setError(null)
    try { await onAction(() => accountsApi.setStudentDomains(account.id, studentDomainIds), 'Student domain assignments updated.') }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Student domain assignments could not be updated.') }
  }

  async function confirmDelete() {
    if (deleteConfirmation !== account.email) return
    setDeleteBusy(true)
    setDeleteError(null)
    try {
      await accountsApi.delete(account.id)
      setDeleteOpen(false)
      setDeleteConfirmation('')
      onDeleted?.(account)
    } catch (cause) {
      setDeleteError(cause instanceof Error ? cause.message : 'The account could not be deleted.')
    } finally {
      setDeleteBusy(false)
    }
  }

  return <article className="app-card account-card">
    <div className="account-card-heading"><div><p className="app-eyebrow">SYSTEM ACCOUNT ID {account.id}</p><h2>{account.name}</h2></div><StatusBadge value={account.active ? 'ACTIVE' : 'INACTIVE'} /></div>
    <p className="account-email">{account.email}</p>
    <dl className="app-kv"><dt>Program</dt><dd>{account.program}</dd><dt>Roles</dt><dd>{account.roles.map((role) => role.replaceAll('_', ' ')).join(', ')}</dd>{account.roles.includes('STUDENT') && <><dt>Student domains</dt><dd>{studentDomainNames.join(', ') || 'None assigned'}</dd></>}{account.roles.includes('DOMAIN_LEAD') && <><dt>Lead domains</dt><dd>{domainNames.join(', ') || 'No active domains'}</dd></>}{account.passwordSetupRequired && <><dt>Password setup</dt><dd>Pending</dd></>}</dl>
    {editing && <form className="app-form account-edit-form" onSubmit={(event) => void save(event)}>
      <div className="app-field"><label htmlFor={`edit-name-${account.id}`}>Name</label><input id={`edit-name-${account.id}`} required maxLength={100} value={name} onChange={(event) => setName(event.target.value)} /></div>
      <div className="app-field"><label htmlFor={`edit-email-${account.id}`}>Email</label><input id={`edit-email-${account.id}`} type="email" required maxLength={255} value={email} onChange={(event) => setEmail(event.target.value)} /></div>
      <div className="app-field"><label htmlFor={`edit-program-${account.id}`}>Program</label><select id={`edit-program-${account.id}`} value={program} onChange={(event) => setProgram(event.target.value)}><option value="TECHNICAL">Technical</option><option value="FOUNDATION">Foundation</option></select></div>
      <div className="app-form-actions"><AppButton type="submit" disabled={busy}>Save details</AppButton><AppButton type="button" variant="secondary" onClick={() => setEditing(false)}>Cancel</AppButton></div>
    </form>}
    {isSuperAdmin && <div className="account-role-options account-role-edit">{allRoles.map((role) => <label key={role}><input type="checkbox" checked={roles.includes(role)} onChange={(event) => setRoles((current) => event.target.checked ? [...current, role] : current.filter((item) => item !== role))} />{role.replaceAll('_', ' ')}</label>)}<AppButton variant="secondary" disabled={busy || rolesUnchanged} onClick={() => void saveRoles()}>Save roles</AppButton></div>}
    {isSuperAdmin && account.roles.includes('STUDENT') && <div className="account-role-edit">
      <span className="app-field-label">Student domains</span>
      <div className="account-choice-options" role="group" aria-label="Student domains">
        {studentDomainOptions.map((domain) => <label key={domain.id}><input type="checkbox" checked={studentDomainIds.includes(domain.id)} onChange={(event) => setStudentDomainIds((current) => event.target.checked ? [...current, domain.id] : current.filter((id) => id !== domain.id))} />{domain.name}</label>)}
      </div>
      <AppButton variant="secondary" disabled={busy || studentDomainsUnchanged} onClick={() => void saveStudentDomains()}>Save student domains</AppButton>
    </div>}
    {isSuperAdmin && <div className="app-inline-form"><label htmlFor={`domain-${account.id}`}>Domain lead assignment</label><select id={`domain-${account.id}`} value={domainId} onChange={(event) => setDomainId(event.target.value)}><option value="">Choose domain</option>{domains.map((domain) => <option key={domain.id} value={domain.id}>{domain.name}</option>)}</select><AppButton variant="secondary" disabled={busy || !domainId} onClick={() => void onAction(() => accountsApi.assignDomain(account.id, Number(domainId)), 'Domain lead assignment saved.')}>Assign</AppButton>{account.domainIds.map((id) => <AppButton key={id} variant="secondary" disabled={busy} onClick={() => { const label = domains.find((domain) => domain.id === id)?.name || `domain ${id}`; if (window.confirm(`Remove ${account.name} from ${label} lead duties?`)) void onAction(() => accountsApi.removeDomain(account.id, id), 'Domain lead assignment removed.') }}>Remove {domains.find((domain) => domain.id === id)?.name || id}</AppButton>)}</div>}
    {error && <p className="app-notice error" role="alert">{error}</p>}
    <div className="app-form-actions account-actions">
      <AppButton variant="secondary" onClick={() => setEditing((value) => !value)}>{editing ? 'Close editor' : 'Edit details'}</AppButton>
      {(isSuperAdmin || isStudentOnly) && <AppButton variant="secondary" disabled={busy} onClick={() => { if (window.confirm(`Send a password ${account.passwordSetupRequired ? 'setup' : 'reset'} link to ${account.email}?`)) void onAction(() => accountsApi.issuePasswordReset(account.id), 'A password link was sent to the account email.') }}>Email password link</AppButton>}
      {(isSuperAdmin || isStudentOnly) && <AppButton variant="secondary" disabled={busy} onClick={() => { const action = account.active ? 'deactivate' : 'activate'; if (window.confirm(`${action[0].toUpperCase()}${action.slice(1)} ${account.name}'s account?`)) void onAction(() => accountsApi.update(account.id, { active: !account.active }), `Account ${action}d.`) }}>{account.active ? 'Deactivate' : 'Activate'}</AppButton>}
      {isSuperAdmin && (account.deletionProtected
        ? <p className="account-deletion-protected">{account.deletionProtectedReason || 'This account is protected from deletion.'}</p>
        : <button className="app-button app-danger-button" type="button" disabled={busy} onClick={() => { setDeleteConfirmation(''); setDeleteError(null); setDeleteOpen(true) }}>Delete account</button>)}
    </div>

    {deleteOpen && <div className="app-dialog-backdrop">
      <div className="app-dialog" role="dialog" aria-modal="true" aria-labelledby={`delete-account-title-${account.id}`}>
        <h2 id={`delete-account-title-${account.id}`}>Delete account</h2>
        <p>Deleting <strong>{account.name}</strong> ({account.email}) immediately revokes access, invalidates all sessions, disconnects GitHub, and clears personal profile details. The member will no longer be able to sign in.</p>
        <p>Projects, tasks, attendance, GitHub contribution history, verification decisions and audit records are retained so institutional history stays intact.</p>
        <label className="app-field"><span>Kernel ID</span><input value={deleteConfirmation} onChange={(event) => setDeleteConfirmation(event.target.value)} placeholder={account.email} autoFocus /></label>
        <small>Type the exact Kernel ID <strong>{account.email}</strong> to enable deletion.</small>
        {deleteError && <p className="app-notice error" role="alert">{deleteError}</p>}
        <div className="app-dialog-actions">
          <button className="app-button secondary" type="button" disabled={deleteBusy} onClick={() => { setDeleteOpen(false); setDeleteConfirmation(''); setDeleteError(null) }}>Cancel</button>
          <button className="app-button app-danger-button" type="button" disabled={deleteBusy || deleteConfirmation !== account.email} onClick={() => void confirmDelete()}>{deleteBusy ? 'Deleting…' : 'Delete account'}</button>
        </div>
      </div>
    </div>}
  </article>
}
