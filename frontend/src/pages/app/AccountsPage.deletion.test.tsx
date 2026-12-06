import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { accountsApi } from '../../api/accounts'
import { domainsApi } from '../../api/domains'
import type { AdminAccount } from '../../api/types'
import AccountsPage from './AccountsPage'

vi.mock('../../api/accounts', () => ({
  accountsApi: {
    list: vi.fn(),
    create: vi.fn(),
    update: vi.fn(),
    setRoles: vi.fn(),
    assignDomain: vi.fn(),
    removeDomain: vi.fn(),
    setStudentDomains: vi.fn(),
    issuePasswordReset: vi.fn(),
    delete: vi.fn(),
  },
}))
vi.mock('../../api/domains', () => ({ domainsApi: { list: vi.fn() } }))

const auth = vi.hoisted(() => ({
  user: { id: 1, name: 'Super Admin', email: 'superadmin@kernel.ac.in', program: 'TECHNICAL', roles: ['SUPER_ADMIN'] as string[] },
}))

vi.mock('../../app/useAuth', () => ({ useAuth: () => auth }))

const api = vi.mocked(accountsApi)
const domains = vi.mocked(domainsApi)

const domain = { id: 2, name: 'Backend', description: 'Server systems', displayOrder: 1, studentAssignable: true }

function account(overrides: Partial<AdminAccount> = {}): AdminAccount {
  return {
    id: 6,
    email: 'student@kernel.ac.in',
    name: 'Alex Thomas',
    program: 'TECHNICAL',
    active: true,
    roles: ['STUDENT'],
    domainIds: [],
    studentDomainIds: [],
    passwordSetupRequired: false,
    deletionProtected: false,
    deletionProtectedReason: null,
    ...overrides,
  }
}

const adminAccount = account({
  id: 1,
  email: 'superadmin@kernel.ac.in',
  name: 'Super Admin',
  roles: ['SUPER_ADMIN'],
  deletionProtected: true,
  deletionProtectedReason: 'You cannot delete the account you are signed in with.',
})

function renderPage(accounts: AdminAccount[] = [adminAccount, account()]) {
  api.list.mockResolvedValue(accounts)
  return render(<AccountsPage />)
}

function cardFor(name: string) {
  return screen.getByRole('heading', { name }).closest('article') as HTMLElement
}

describe('AccountsPage account deletion', () => {
  beforeEach(() => {
    auth.user = { id: 1, name: 'Super Admin', email: 'superadmin@kernel.ac.in', program: 'TECHNICAL', roles: ['SUPER_ADMIN'] }
    api.list.mockReset()
    api.delete.mockReset()
    api.delete.mockResolvedValue(undefined)
    domains.list.mockReset()
    domains.list.mockResolvedValue([domain])
  })

  it('shows a delete action for eligible accounts and identifies protected accounts', async () => {
    renderPage()

    const student = await screen.findByRole('heading', { name: 'Alex Thomas' })
    const studentCard = student.closest('article') as HTMLElement
    expect(within(studentCard).getByRole('button', { name: 'Delete account' })).toBeEnabled()

    const adminCard = cardFor('Super Admin')
    expect(within(adminCard).queryByRole('button', { name: 'Delete account' })).not.toBeInTheDocument()
    expect(within(adminCard).getByText('You cannot delete the account you are signed in with.')).toBeInTheDocument()
  })

  it('hides deletion controls from non-Super Admin users', async () => {
    auth.user = { id: 9, name: 'Core Member', email: 'core@kernel.ac.in', program: 'TECHNICAL', roles: ['CORE_MEMBER'] }
    renderPage([account()])

    const studentCard = (await screen.findByRole('heading', { name: 'Alex Thomas' })).closest('article') as HTMLElement
    expect(within(studentCard).queryByRole('button', { name: 'Delete account' })).not.toBeInTheDocument()
  })

  it('requires the exact Kernel ID before enabling the final delete action', async () => {
    const user = userEvent.setup()
    renderPage()

    const studentCard = (await screen.findByRole('heading', { name: 'Alex Thomas' })).closest('article') as HTMLElement
    await user.click(within(studentCard).getByRole('button', { name: 'Delete account' }))

    const dialog = screen.getByRole('dialog')
    expect(within(dialog).getByText(/immediately revokes access/i)).toBeInTheDocument()
    expect(within(dialog).getByText(/GitHub contribution history/i)).toBeInTheDocument()
    const confirm = within(dialog).getByRole('button', { name: 'Delete account' })
    expect(confirm).toBeDisabled()

    await user.type(within(dialog).getByLabelText('Kernel ID'), 'student@kernel')
    expect(confirm).toBeDisabled()

    await user.type(within(dialog).getByLabelText('Kernel ID'), '.ac.in')
    expect(confirm).toBeEnabled()
  })

  it('deletes the account and refreshes the account list', async () => {
    const user = userEvent.setup()
    renderPage()

    const studentCard = (await screen.findByRole('heading', { name: 'Alex Thomas' })).closest('article') as HTMLElement
    await user.click(within(studentCard).getByRole('button', { name: 'Delete account' }))
    const dialog = screen.getByRole('dialog')
    await user.type(within(dialog).getByLabelText('Kernel ID'), 'student@kernel.ac.in')
    await user.click(within(dialog).getByRole('button', { name: 'Delete account' }))

    await waitFor(() => expect(api.delete).toHaveBeenCalledWith(6))
    expect(await screen.findByText(/Alex Thomas \(student@kernel.ac.in\) was deleted/)).toBeInTheDocument()
    await waitFor(() => expect(api.list).toHaveBeenCalledTimes(2))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('shows deletion errors inside the confirmation dialog and keeps it open', async () => {
    const user = userEvent.setup()
    api.delete.mockRejectedValue(new Error('The last active Super Admin cannot be deleted'))
    renderPage()

    const studentCard = (await screen.findByRole('heading', { name: 'Alex Thomas' })).closest('article') as HTMLElement
    await user.click(within(studentCard).getByRole('button', { name: 'Delete account' }))
    const dialog = screen.getByRole('dialog')
    await user.type(within(dialog).getByLabelText('Kernel ID'), 'student@kernel.ac.in')
    await user.click(within(dialog).getByRole('button', { name: 'Delete account' }))

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('The last active Super Admin cannot be deleted')
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    expect(api.list).toHaveBeenCalledTimes(1)
  })
})
