/**
 * Pure validation model for the administrative account-creation form.
 *
 * Validation is derived from a single snapshot of the current values, so the
 * UI can never validate against stale state (the previous implementation ran
 * validation inside state-update handlers and produced a false "choose a
 * domain" error immediately after a domain was selected).
 *
 * These rules intentionally mirror the backend contract; they are a usability
 * aid only. The server remains the authority and re-validates every request.
 */
export type AccountFormField = 'name' | 'email' | 'roles' | 'password' | 'confirm' | 'domains'

export type AccountFormErrors = Partial<Record<AccountFormField, string>>

export interface AccountFormValues {
  name: string
  email: string
  roles: string[]
  password: string
  confirmPassword: string
  requiresInitialPassword: boolean
  requiresDomains: boolean
  domainIds: number[]
}

export const ACCOUNT_FIELD_LABELS: Record<AccountFormField, string> = {
  name: 'Full name',
  email: 'Email address',
  roles: 'Roles',
  password: 'Initial password',
  confirm: 'Confirm password',
  domains: 'Domain Lead domains',
}

export const ACCOUNT_FIELD_ORDER: AccountFormField[] = ['name', 'email', 'roles', 'password', 'confirm', 'domains']

/** Element id focused/scrolled to when a field is invalid. */
export const ACCOUNT_FIELD_INPUT_IDS: Record<AccountFormField, string> = {
  name: 'account-name',
  email: 'account-email',
  roles: 'account-roles',
  password: 'account-password',
  confirm: 'account-confirm-password',
  domains: 'account-domains',
}

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

export function validateAccountForm(values: AccountFormValues): AccountFormErrors {
  const errors: AccountFormErrors = {}

  if (!values.name.trim()) errors.name = 'Enter the member’s full name.'
  if (!values.email.trim()) errors.email = 'Enter the email address the member will sign in with.'
  else if (!EMAIL_PATTERN.test(values.email.trim())) errors.email = 'Enter a valid email address, such as name@university.edu.'

  if (values.roles.length === 0) errors.roles = 'Choose at least one role.'

  if (values.requiresInitialPassword) {
    if (!values.password) errors.password = 'Set an initial password so the member can sign in right away.'
    else if (values.password.length < 12) errors.password = 'The initial password must be at least 12 characters.'
    else if (values.password.length > 128) errors.password = 'The initial password must be 128 characters or fewer.'

    if (!values.confirmPassword) errors.confirm = 'Re-enter the initial password to confirm it.'
    else if (values.confirmPassword !== values.password) errors.confirm = 'Passwords do not match.'
  }

  if (values.requiresDomains && values.domainIds.length === 0) {
    errors.domains = 'Choose at least one domain for a Domain Lead.'
  }

  return errors
}

export function errorSummary(errors: AccountFormErrors): string {
  const labels = ACCOUNT_FIELD_ORDER.filter((field) => errors[field]).map((field) => ACCOUNT_FIELD_LABELS[field])
  return labels.length ? `Fix these fields before creating the account: ${labels.join(', ')}.` : ''
}

export function firstInvalidField(errors: AccountFormErrors): AccountFormField | null {
  return ACCOUNT_FIELD_ORDER.find((field) => errors[field]) ?? null
}
