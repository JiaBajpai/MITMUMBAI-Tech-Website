import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client'
import Login from './Login'

const auth = vi.hoisted(() => ({
  signIn: vi.fn<(email: string, password: string) => Promise<void>>(),
  isAuthenticated: false,
}))

vi.mock('../app/useAuth', () => ({ useAuth: () => auth }))

function renderLogin() {
  return render(<MemoryRouter><Login /></MemoryRouter>)
}

describe('Login', () => {
  beforeEach(() => {
    auth.isAuthenticated = false
    auth.signIn.mockReset()
    auth.signIn.mockResolvedValue(undefined)
  })

  it('presents the identifier as a Kernel ID', () => {
    renderLogin()

    expect(screen.getByLabelText('Kernel ID')).toHaveAttribute('placeholder', 'Enter your Kernel ID')
    expect(screen.getByLabelText('Kernel ID')).toHaveAttribute('type', 'email')
    expect(screen.queryByLabelText(/Email address/i)).not.toBeInTheDocument()
  })

  it('toggles password visibility with an accessible button', async () => {
    const user = userEvent.setup()
    renderLogin()

    const password = screen.getByLabelText('Password')
    expect(password).toHaveAttribute('type', 'password')

    await user.click(screen.getByRole('button', { name: 'Show password' }))
    expect(password).toHaveAttribute('type', 'text')
    expect(screen.getByRole('button', { name: 'Hide password' })).toHaveAttribute('aria-pressed', 'true')

    await user.click(screen.getByRole('button', { name: 'Hide password' }))
    expect(password).toHaveAttribute('type', 'password')
    expect(screen.getByRole('button', { name: 'Show password' })).toHaveAttribute('aria-pressed', 'false')
  })

  it('submits a trimmed Kernel ID with the unchanged password', async () => {
    const { container } = renderLogin()
    fireEvent.change(screen.getByLabelText('Kernel ID'), { target: { value: '  Student@Kernel.ac.in  ' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'Kernel@123' } })

    fireEvent.submit(container.querySelector('form')!)

    expect(auth.signIn).toHaveBeenCalledWith('Student@Kernel.ac.in', 'Kernel@123')
  })

  it('shows Kernel ID terminology for rejected credentials', async () => {
    auth.signIn.mockRejectedValueOnce(new ApiError('Invalid credentials', 401))
    const { container } = renderLogin()
    fireEvent.change(screen.getByLabelText('Kernel ID'), { target: { value: 'student@kernel.ac.in' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'wrong' } })

    fireEvent.submit(container.querySelector('form')!)

    expect(await screen.findByRole('alert')).toHaveTextContent('That Kernel ID and password combination was not accepted.')
  })
})
