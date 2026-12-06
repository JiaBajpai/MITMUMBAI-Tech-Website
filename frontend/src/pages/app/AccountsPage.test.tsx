import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { accountsApi } from '../../api/accounts'
import { ApiError } from '../../api/client'
import type { AdminAccount, CreateAccountRequest, Domain } from '../../api/types'
import { AccountCard, CreateAccountForm } from './AccountsPage'

const domains: Domain[] = [
  { id: 1, name: 'General', description: 'Club-wide', displayOrder: 1, studentAssignable: false },
  { id: 2, name: 'Frontend', description: 'Web UI', displayOrder: 2, studentAssignable: true },
  { id: 3, name: 'Backend', description: 'APIs', displayOrder: 3, studentAssignable: true },
  { id: 4, name: 'AI/ML/IoT', description: 'Legacy combined scope', displayOrder: 4, studentAssignable: false },
  { id: 5, name: 'Competitive Programming', description: 'Contests', displayOrder: 5, studentAssignable: true },
  { id: 6, name: 'AI/ML', description: 'Machine learning', displayOrder: 6, studentAssignable: true },
  { id: 7, name: 'IoT', description: 'Embedded', displayOrder: 7, studentAssignable: true },
  { id: 8, name: 'Foundational', description: 'Fundamentals', displayOrder: 8, studentAssignable: true },
]

const validPassword = 'DirectPassword#2026'

type User = ReturnType<typeof userEvent.setup>

function renderForm(onCreate = vi.fn<(request: CreateAccountRequest) => Promise<void>>().mockResolvedValue(undefined), isSuperAdmin = true) {
  render(<CreateAccountForm isSuperAdmin={isSuperAdmin} domains={domains} busy={false} onCancel={() => {}} onCreate={onCreate} />)
  return { onCreate }
}

async function fillAdminDetails(user: User, overrides: { name?: string; email?: string; password?: string; confirmPassword?: string } = {}) {
  const name = overrides.name ?? 'New Member'
  const email = overrides.email ?? 'new.member@kernel.ac.in'
  const password = overrides.password ?? validPassword
  const confirmPassword = overrides.confirmPassword ?? password
  if (name) await user.type(screen.getByLabelText('Full name'), name)
  if (email) await user.type(screen.getByLabelText('Email address'), email)
  if (password) await user.type(screen.getByLabelText('Initial password'), password)
  if (confirmPassword) await user.type(screen.getByLabelText('Confirm password'), confirmPassword)
}

function group(name: string) {
  return screen.getByRole('group', { name })
}

function checkboxIn(groupName: string, name: string) {
  return within(group(groupName)).getByRole('checkbox', { name })
}

async function submit(user: User) {
  await user.click(screen.getByRole('button', { name: 'Create account' }))
}

describe('CreateAccountForm', () => {
  it('creates an account with the reported role combination and a domain assignment', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user)
    await user.click(screen.getByLabelText('CORE MEMBER'))
    await user.click(screen.getByLabelText('DOMAIN LEAD'))
    // STUDENT is selected by default and must not be toggled off.
    await user.click(checkboxIn('Domain Lead domains', 'Backend'))
    await user.click(checkboxIn('Student Domains', 'Backend'))
    await submit(user)

    expect(onCreate).toHaveBeenCalledTimes(1)
    expect(onCreate.mock.calls[0][0]).toMatchObject({
      roles: expect.arrayContaining(['CORE_MEMBER', 'DOMAIN_LEAD', 'STUDENT']),
      domainIds: [3],
      studentDomainIds: [3],
      password: validPassword,
    })
    expect(screen.queryByText(/Resolve the highlighted fields/)).not.toBeInTheDocument()
  })

  it('never offers the removed FACULTY role', async () => {
    const user = userEvent.setup()
    renderForm()
    await fillAdminDetails(user)
    expect(within(group('Roles')).queryByRole('checkbox', { name: 'FACULTY' })).not.toBeInTheDocument()
  })

  it('creates a CORE_MEMBER account without requiring domain assignment', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user)
    await user.click(screen.getByLabelText('CORE MEMBER'))
    await submit(user)

    expect(onCreate).toHaveBeenCalledTimes(1)
    expect(onCreate.mock.calls[0][0]).toMatchObject({ roles: expect.arrayContaining(['CORE_MEMBER', 'STUDENT']), domainIds: [], studentDomainIds: [] })
    expect(screen.queryByLabelText('Domain Lead domains')).not.toBeInTheDocument()
  })

  it('creates a DOMAIN_LEAD account with multiple domain assignments', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user)
    await user.click(screen.getByLabelText('DOMAIN LEAD'))
    await user.click(checkboxIn('Domain Lead domains', 'Frontend'))
    await user.click(checkboxIn('Domain Lead domains', 'Backend'))
    await submit(user)

    expect(onCreate).toHaveBeenCalledTimes(1)
    expect(onCreate.mock.calls[0][0]).toMatchObject({
      roles: expect.arrayContaining(['DOMAIN_LEAD', 'STUDENT']),
      domainIds: [2, 3],
    })
  })

  it('shows Student Domains only when STUDENT is selected', async () => {
    const user = userEvent.setup()
    renderForm()
    await fillAdminDetails(user)
    expect(group('Student Domains')).toBeInTheDocument()

    await user.click(screen.getByLabelText('STUDENT'))
    expect(screen.queryByRole('group', { name: 'Student Domains' })).not.toBeInTheDocument()
  })

  it('does not show Student Domains to CORE_MEMBER creators', () => {
    renderForm(undefined, false)
    expect(screen.queryByRole('group', { name: 'Student Domains' })).not.toBeInTheDocument()
  })

  it('creates a student with multiple technical domains', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user)
    for (const name of ['Backend', 'Frontend', 'AI/ML', 'IoT', 'Competitive Programming', 'Foundational']) {
      await user.click(checkboxIn('Student Domains', name))
    }
    await submit(user)

    expect(onCreate).toHaveBeenCalledTimes(1)
    expect(onCreate.mock.calls[0][0]).toMatchObject({
      roles: expect.arrayContaining(['STUDENT']),
      domainIds: [],
      studentDomainIds: expect.arrayContaining([2, 3, 5, 6, 7, 8]),
    })
    expect(within(group('Student Domains')).getByRole('checkbox', { name: 'Backend' })).toBeChecked()
    expect(screen.getByText(/Selected: .*Backend/)).toBeInTheDocument()
  })

  it('shows field-specific errors for every missing required field', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await submit(user)

    expect(onCreate).not.toHaveBeenCalled()
    expect(screen.getByText('Enter the member’s full name.')).toBeInTheDocument()
    expect(screen.getByText('Enter the email address the member will sign in with.')).toBeInTheDocument()
    expect(screen.getByText('Set an initial password so the member can sign in right away.')).toBeInTheDocument()
    expect(screen.getByText('Re-enter the initial password to confirm it.')).toBeInTheDocument()
    expect(screen.getByText(/Fix these fields before creating the account/)).toBeInTheDocument()
    expect(screen.getByLabelText('Full name')).toHaveFocus()
  })

  it('rejects a short initial password and explains the requirement', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user, { password: 'short', confirmPassword: 'short' })
    await submit(user)

    expect(onCreate).not.toHaveBeenCalled()
    expect(screen.getByText('The initial password must be at least 12 characters.')).toBeInTheDocument()
  })

  it('rejects mismatched password confirmation', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user, { confirmPassword: 'DifferentPassword#2026' })
    await submit(user)

    expect(onCreate).not.toHaveBeenCalled()
    expect(screen.getByText('Passwords do not match.')).toBeInTheDocument()
  })

  it('invalidates a malformed email address', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user, { email: 'not-an-email' })
    await submit(user)

    expect(onCreate).not.toHaveBeenCalled()
    expect(screen.getByText(/Enter a valid email address/)).toBeInTheDocument()
  })

  it('requires a domain when DOMAIN_LEAD is selected', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user)
    await user.click(screen.getByLabelText('DOMAIN LEAD'))
    await submit(user)

    expect(onCreate).not.toHaveBeenCalled()
    expect(screen.getByText('Choose at least one domain for a Domain Lead.')).toBeInTheDocument()
  })

  it('clears the domain error as soon as a domain is chosen', async () => {
    const user = userEvent.setup()
    renderForm()
    await fillAdminDetails(user)
    await user.click(screen.getByLabelText('DOMAIN LEAD'))
    await submit(user)
    expect(screen.getByText('Choose at least one domain for a Domain Lead.')).toBeInTheDocument()

    await user.click(checkboxIn('Domain Lead domains', 'Backend'))
    expect(screen.queryByText('Choose at least one domain for a Domain Lead.')).not.toBeInTheDocument()
  })

  it('requires at least one role', async () => {
    const user = userEvent.setup()
    const { onCreate } = renderForm()
    await fillAdminDetails(user)
    // STUDENT starts selected; remove it and DOMAIN LEAD is never added.
    await user.click(screen.getByLabelText('STUDENT'))
    await submit(user)

    expect(onCreate).not.toHaveBeenCalled()
    expect(screen.getByText('Choose at least one role.')).toBeInTheDocument()
  })

  it('surfaces backend field validation errors on the matching fields', async () => {
    const user = userEvent.setup()
    const onCreate = vi.fn<(request: CreateAccountRequest) => Promise<void>>()
      .mockRejectedValue(new ApiError('One or more fields are invalid.', 400, 'VALIDATION_FAILED', {
        email: 'An account with this email already exists.',
        domainIds: 'A requested domain does not exist.',
      }))
    renderForm(onCreate)
    await fillAdminDetails(user)
    await user.click(screen.getByLabelText('DOMAIN LEAD'))
    await user.click(checkboxIn('Domain Lead domains', 'Backend'))
    await submit(user)

    expect(onCreate).toHaveBeenCalledTimes(1)
    expect(await screen.findByText('An account with this email already exists.')).toBeInTheDocument()
    expect(screen.getByText('A requested domain does not exist.')).toBeInTheDocument()
    expect(screen.getByText('One or more fields are invalid.')).toBeInTheDocument()
  })

  it('surfaces a duplicate email API error in the form', async () => {
    const user = userEvent.setup()
    const onCreate = vi.fn<(request: CreateAccountRequest) => Promise<void>>()
      .mockRejectedValue(new ApiError('An account with this email already exists.', 409, 'CONFLICT'))
    renderForm(onCreate)
    await fillAdminDetails(user)
    await submit(user)

    expect(await screen.findByText('An account with this email already exists.')).toBeInTheDocument()
  })

  it('prevents duplicate submissions while a create request is in flight', async () => {
    const user = userEvent.setup()
    let resolveCreate: (() => void) | undefined
    const onCreate = vi.fn<(request: CreateAccountRequest) => Promise<void>>(
      () => new Promise<void>((resolve) => { resolveCreate = resolve }),
    )
    renderForm(onCreate)
    await fillAdminDetails(user)

    await submit(user)
    expect(onCreate).toHaveBeenCalledTimes(1)
    const creating = screen.getByRole('button', { name: 'Creating…' })
    expect(creating).toBeDisabled()
    await user.click(creating)
    expect(onCreate).toHaveBeenCalledTimes(1)

    resolveCreate?.()
  })
})

describe('AccountCard student domains', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  function account(overrides: Partial<AdminAccount> = {}): AdminAccount {
    return {
      id: 6,
      email: 'student@kernel.ac.in',
      name: 'Alex Thomas',
      program: 'TECHNICAL',
      active: true,
      roles: ['STUDENT'],
      domainIds: [],
      studentDomainIds: [2],
      passwordSetupRequired: false,
      deletionProtected: false,
      deletionProtectedReason: null,
      ...overrides,
    }
  }

  function renderCard(onAction: (action: () => Promise<unknown>, message: string) => Promise<boolean>) {
    render(<AccountCard account={account()} domains={domains} isSuperAdmin busy={false} onAction={onAction} />)
  }

  it('displays the assigned student domains', () => {
    renderCard(vi.fn().mockResolvedValue(true))
    expect(screen.getAllByText('Student domains').length).toBeGreaterThan(0)
    expect(group('Student domains')).toBeInTheDocument()
    expect(within(group('Student domains')).getByRole('checkbox', { name: 'Frontend' })).toBeChecked()
  })

  it('adds and removes student domains and persists the full selection', async () => {
    const user = userEvent.setup()
    const update = vi.spyOn(accountsApi, 'setStudentDomains').mockResolvedValue(account())
    const onAction = vi.fn(async (action: () => Promise<unknown>) => { await action(); return true })
    renderCard(onAction)

    await user.click(within(group('Student domains')).getByRole('checkbox', { name: 'Backend' }))
    await user.click(screen.getByRole('button', { name: 'Save student domains' }))
    expect(update).toHaveBeenCalledWith(6, [2, 3])

    await user.click(within(group('Student domains')).getByRole('checkbox', { name: 'Frontend' }))
    await user.click(screen.getByRole('button', { name: 'Save student domains' }))
    expect(update).toHaveBeenLastCalledWith(6, [3])
  })

  it('hides student domain controls for non-student accounts', () => {
    render(<AccountCard account={account({ roles: ['DOMAIN_LEAD'], studentDomainIds: [] })} domains={domains} isSuperAdmin busy={false} onAction={vi.fn().mockResolvedValue(true)} />)
    expect(screen.queryByRole('group', { name: 'Student domains' })).not.toBeInTheDocument()
  })
})
