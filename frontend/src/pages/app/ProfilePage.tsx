import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { githubApi } from '../../api/github'
import { profileApi } from '../../api/profile'
import type { UserProfile } from '../../api/types'
import { AppButton, EmptyState, ErrorState, LoadingState, PageHeader, StatusBadge } from '../../components/app/AppUI'
import { useRemoteData } from '../../hooks/useRemoteData'

type EditableProfile = Pick<UserProfile, 'bio' | 'avatarUrl' | 'githubUrl' | 'linkedinUrl' | 'phone'>
const empty: EditableProfile = { bio: '', avatarUrl: '', githubUrl: '', linkedinUrl: '', phone: '' }

export default function ProfilePage() {
  const load = useCallback((signal: AbortSignal) => profileApi.get(signal), [])
  const { data, loading, error, reload } = useRemoteData('my-profile', load)
  const loadGithub = useCallback((signal: AbortSignal) => githubApi.profile(signal), [])
  const github = useRemoteData('my-github-profile', loadGithub)
  const [form, setForm] = useState<EditableProfile>(empty)
  const [saving, setSaving] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [formError, setFormError] = useState<string | null>(null)
  // eslint-disable-next-line react-hooks/set-state-in-effect -- hydrate editable fields after the profile request resolves
  useEffect(() => { if (data) setForm({ bio: data.bio || '', avatarUrl: data.avatarUrl || '', githubUrl: data.githubUrl || '', linkedinUrl: data.linkedinUrl || '', phone: data.phone || '' }) }, [data])

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSaving(true); setNotice(null); setFormError(null)
    try {
      const updated = await profileApi.update(form)
      setForm({ bio: updated.bio || '', avatarUrl: updated.avatarUrl || '', githubUrl: updated.githubUrl || '', linkedinUrl: updated.linkedinUrl || '', phone: updated.phone || '' })
      setNotice('Your profile was updated.')
      reload()
    } catch (cause) { setFormError(cause instanceof Error ? cause.message : 'Profile update failed.') }
    finally { setSaving(false) }
  }

  const update = (field: keyof EditableProfile, value: string) => setForm((current) => ({ ...current, [field]: value }))
  return <div className="app-page">
    <PageHeader eyebrow="MEMBERS CORNER / ACCOUNT" title="My profile" description="Review your account information and update the profile details available to you." />
    {loading && <LoadingState label="Loading profile" />}{error && <ErrorState error={error} onRetry={reload} />}
    {data && <div className="app-two-col profile-layout">
      <section className="app-card"><h2>Account information</h2><dl className="app-kv"><dt>Name</dt><dd>{data.name}</dd><dt>Email</dt><dd>{data.email}</dd><dt>Program</dt><dd>{data.program}</dd><dt>Roles</dt><dd>{data.roles.join(', ')}</dd><dt>User ID</dt><dd>{data.userId}</dd></dl></section>
      <section className="app-card"><h2>Profile details</h2>{notice && <p className="app-notice success" role="status">{notice}</p>}{formError && <p className="app-notice error" role="alert">{formError}</p>}
        <form className="app-form profile-form" onSubmit={(event) => void save(event)}>
          <div className="app-field span-2"><label htmlFor="profile-bio">Bio</label><textarea id="profile-bio" maxLength={500} value={form.bio || ''} onChange={(event) => update('bio', event.target.value)} /><small>{(form.bio || '').length}/500</small></div>
          <div className="app-field span-2"><label htmlFor="profile-avatar">Avatar URL</label><input id="profile-avatar" type="url" maxLength={500} value={form.avatarUrl || ''} onChange={(event) => update('avatarUrl', event.target.value)} /></div>
          <div className="app-field"><label htmlFor="profile-github">GitHub profile URL</label><input id="profile-github" type="url" maxLength={255} value={form.githubUrl || ''} onChange={(event) => update('githubUrl', event.target.value)} /></div>
          <div className="app-field"><label htmlFor="profile-linkedin">LinkedIn profile URL</label><input id="profile-linkedin" type="url" maxLength={255} value={form.linkedinUrl || ''} onChange={(event) => update('linkedinUrl', event.target.value)} /></div>
          <div className="app-field"><label htmlFor="profile-phone">Phone</label><input id="profile-phone" type="tel" maxLength={20} pattern="\+?[0-9\s-]{7,20}" value={form.phone || ''} onChange={(event) => update('phone', event.target.value)} /></div>
          <div className="app-form-actions"><AppButton type="submit" disabled={saving}>{saving ? 'Saving…' : 'Save profile'}</AppButton></div>
        </form>
      </section>
    </div>}
    <section className="app-card app-content-section">
      <div className="app-section-title-row">
        <h2>GitHub activity</h2>
        <Link className="app-button secondary" to="/app/integrations">Manage connection</Link>
      </div>
      {github.loading && <LoadingState label="Loading GitHub profile" />}
      {github.error && <ErrorState error={github.error} onRetry={github.reload} />}
      {github.data && !github.data.connected && <EmptyState title="GitHub is not connected">Connect GitHub to show identity-mapped commits, pull requests and issues here. Only activity matched to your GitHub account is shown.</EmptyState>}
      {github.data?.connected && github.data && <>
        <dl className="app-kv">
          <dt>GitHub username</dt>
          <dd>{github.data.profileUrl ? <a className="app-inline-link" href={github.data.profileUrl} target="_blank" rel="noreferrer">{github.data.username} ↗</a> : github.data.username || '—'}</dd>
          <dt>Contributions</dt>
          <dd>{github.data.totalContributions} total · {github.data.verifiedContributions} verified</dd>
        </dl>
        <h3>Projects with mapped contributions</h3>
        {github.data.projects.length
          ? <div className="app-table-wrap"><table className="app-table"><thead><tr><th>Project</th><th>Status</th><th>Contributions</th><th>Verified</th></tr></thead><tbody>{github.data.projects.map((project) => <tr key={project.projectId}><td><Link className="app-inline-link" to={`/app/projects/${project.projectId}`}>{project.projectName}</Link></td><td><StatusBadge value={project.projectStatus} /></td><td>{project.contributions}</td><td>{project.verifiedContributions}</td></tr>)}</tbody></table></div>
          : <p className="app-muted">No linked-repository contributions have been matched to this account yet.</p>}
        <h3>Recent GitHub activity</h3>
        {github.data.recentActivity.length
          ? <div className="app-table-wrap"><table className="app-table"><thead><tr><th>Activity</th><th>Title</th><th>Repository</th><th>When</th></tr></thead><tbody>{github.data.recentActivity.map((item, index) => <tr key={`${item.type}-${item.url}-${index}`}><td><StatusBadge value={item.type} /></td><td><a className="app-inline-link" href={item.url} target="_blank" rel="noreferrer">{item.title}</a></td><td>{item.repositoryFullName}</td><td>{new Date(item.occurredAt).toLocaleString()}</td></tr>)}</tbody></table></div>
          : <p className="app-muted">No recent activity was found in currently linked repositories.</p>}
      </>}
    </section>
  </div>
}
