import { describe, expect, it } from 'vitest'
import {
  ACCOUNT_FIELD_ORDER,
  errorSummary,
  firstInvalidField,
  validateAccountForm,
  type AccountFormValues,
} from './accountFormValidation'

function values(overrides: Partial<AccountFormValues> = {}): AccountFormValues {
  return {
    name: 'New Member',
    email: 'new.member@kernel.ac.in',
    roles: ['STUDENT'],
    password: 'DirectPassword#2026',
    confirmPassword: 'DirectPassword#2026',
    requiresInitialPassword: true,
    requiresDomains: false,
    domainIds: [],
    ...overrides,
  }
}

describe('validateAccountForm', () => {
  it('accepts a valid student account', () => {
    expect(validateAccountForm(values())).toEqual({})
  })

  it('accepts the reported CORE_MEMBER + DOMAIN_LEAD + STUDENT combination', () => {
    const errors = validateAccountForm(values({
      roles: ['CORE_MEMBER', 'DOMAIN_LEAD', 'STUDENT'],
      requiresDomains: true,
      domainIds: [3],
    }))
    expect(errors).toEqual({})
  })

  it('requires name and email', () => {
    const errors = validateAccountForm(values({ name: '   ', email: '' }))
    expect(errors.name).toBeTruthy()
    expect(errors.email).toBeTruthy()
  })

  it('requires a syntactically valid email', () => {
    expect(validateAccountForm(values({ email: 'invalid' })).email).toBeTruthy()
  })

  it('requires at least one role', () => {
    expect(validateAccountForm(values({ roles: [] })).roles).toBeTruthy()
  })

  it('enforces password minimum and maximum length', () => {
    expect(validateAccountForm(values({ password: 'short', confirmPassword: 'short' })).password).toBeTruthy()
    expect(validateAccountForm(values({ password: 'x'.repeat(129), confirmPassword: 'x'.repeat(129) })).password).toBeTruthy()
  })

  it('requires a matching password confirmation', () => {
    expect(validateAccountForm(values({ confirmPassword: '' })).confirm).toBeTruthy()
    expect(validateAccountForm(values({ confirmPassword: 'Mismatch#2026' })).confirm).toBeTruthy()
  })

  it('does not require a password when initial passwords are not supplied by the actor', () => {
    const errors = validateAccountForm(values({ requiresInitialPassword: false, password: '', confirmPassword: '' }))
    expect(errors.password).toBeUndefined()
    expect(errors.confirm).toBeUndefined()
  })

  it('requires a domain only for a Domain Lead', () => {
    expect(validateAccountForm(values({ requiresDomains: true })).domains).toBeTruthy()
    expect(validateAccountForm(values({ requiresDomains: true, domainIds: [2] })).domains).toBeUndefined()
    expect(validateAccountForm(values({ requiresDomains: false, domainIds: [] })).domains).toBeUndefined()
  })
})

describe('errorSummary', () => {
  it('names every invalid field in display order', () => {
    const summary = errorSummary({ email: 'x', password: 'y', domains: 'z' })
    expect(summary).toBe('Fix these fields before creating the account: Email address, Initial password, Domain Lead domains.')
  })

  it('is empty when there are no errors', () => {
    expect(errorSummary({})).toBe('')
  })
})

describe('firstInvalidField', () => {
  it('returns the first field in display order', () => {
    expect(firstInvalidField({ domains: 'z', name: 'x' })).toBe('name')
    expect(firstInvalidField({})).toBeNull()
    expect(ACCOUNT_FIELD_ORDER[0]).toBe('name')
  })
})
