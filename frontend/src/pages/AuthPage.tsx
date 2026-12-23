import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import {
  AlertCircle,
  ArrowRight,
  Eye,
  EyeOff,
  Leaf,
  Lock,
  Mail,
  Phone,
  RefreshCw,
  User as UserIcon,
  Zap,
} from 'lucide-react';
import { useLocation, useNavigate } from 'react-router-dom';
import { BffApiError } from '../api/bffClient';
import type { UserProfile, UserRole } from '../api/types';
import { AuthShowcase3D } from '../components/three/AuthShowcase3D';
import { useAuth } from '../context/authContext';
import { useToast } from '../context/toastContext';

interface FieldErrors {
  identifier?: string;
  email?: string;
  username?: string;
  phone?: string;
  password?: string;
}

interface GoogleCredentialResponse {
  credential?: string;
}

interface GooglePromptMomentNotification {
  isNotDisplayed: () => boolean;
  isSkippedMoment: () => boolean;
}

interface GoogleIdentityAccountsId {
  initialize: (config: {
    client_id: string;
    callback: (response: GoogleCredentialResponse) => void;
    auto_select?: boolean;
    cancel_on_tap_outside?: boolean;
    use_fedcm_for_prompt?: boolean;
  }) => void;
  renderButton: (
    parent: HTMLElement,
    options: {
      type?: 'standard' | 'icon';
      theme?: 'outline' | 'filled_blue' | 'filled_black';
      size?: 'large' | 'medium' | 'small';
      text?: 'signin_with' | 'signup_with' | 'continue_with' | 'signin';
      shape?: 'rectangular' | 'pill' | 'circle' | 'square';
      width?: number;
    },
  ) => void;
  prompt: (momentListener?: (notification: GooglePromptMomentNotification) => void) => void;
}

declare global {
  interface Window {
    google?: {
      accounts?: {
        id?: GoogleIdentityAccountsId;
      };
    };
  }
}

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const REMEMBER_IDENTIFIER_KEY = 'voltgrid.remember_identifier';

function GoogleLogoMark() {
  return (
    <svg className="h-4.5 w-4.5 shrink-0" viewBox="0 0 24 24" aria-hidden="true">
      <path
        fill="#4285F4"
        d="M23.745 12.27c0-.7-.06-1.4-.19-2.07H12v4.51h6.6c-.29 1.52-1.14 2.82-2.4 3.68v3.05h3.88c2.27-2.09 3.665-5.17 3.665-9.17Z"
      />
      <path
        fill="#34A853"
        d="M12 24c3.3 0 6.08-1.09 8.1-2.96l-3.88-3.05c-1.09.74-2.48 1.18-4.22 1.18-3.24 0-5.99-2.19-6.97-5.13H1.02v3.14C3.03 21.18 7.21 24 12 24Z"
      />
      <path
        fill="#FBBC05"
        d="M5.03 14.04A7.19 7.19 0 0 1 4.65 12c0-.71.13-1.4.38-2.04V6.82H1.02A11.97 11.97 0 0 0 0 12c0 1.94.46 3.77 1.02 5.18l4.01-3.14Z"
      />
      <path
        fill="#EA4335"
        d="M12 4.75c1.8 0 3.41.62 4.68 1.84l3.51-3.51C18.07 1.19 15.3 0 12 0 7.21 0 3.03 2.82 1.02 6.82l4.01 3.14c.98-2.94 3.73-5.21 6.97-5.21Z"
      />
    </svg>
  );
}

export function AuthPage({ mode }: { mode: 'login' | 'register' }) {
  const { login, register, loginWithGoogle, sessionExpiredMessage, clearExpiredMessage } =
    useAuth();
  const { pushToast } = useToast();
  const navigate = useNavigate();
  const location = useLocation();
  const redirectTarget = (location.state as { from?: string } | null)?.from;
  const isRegister = mode === 'register';

  const [identifier, setIdentifier] = useState(() => {
    try {
      return window.localStorage.getItem(REMEMBER_IDENTIFIER_KEY) ?? '';
    } catch {
      return '';
    }
  });
  const [rememberMe, setRememberMe] = useState<boolean>(() => {
    try {
      return Boolean(window.localStorage.getItem(REMEMBER_IDENTIFIER_KEY));
    } catch {
      return false;
    }
  });
  const [email, setEmail] = useState('');
  const [username, setUsername] = useState('');
  const [phone, setPhone] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [role, setRole] = useState<UserRole>('DRIVER');
  const [submitting, setSubmitting] = useState(false);
  const [googleSubmitting, setGoogleSubmitting] = useState(false);
  const [googleReady, setGoogleReady] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [canRetry, setCanRetry] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});

  const googleOverlayRef = useRef<HTMLDivElement | null>(null);
  const roleRef = useRef<UserRole>(role);
  const isRegisterRef = useRef<boolean>(isRegister);
  const googleClientId = (import.meta.env.VITE_GOOGLE_CLIENT_ID as string | undefined)?.trim();

  useEffect(() => {
    roleRef.current = role;
  }, [role]);

  useEffect(() => {
    isRegisterRef.current = isRegister;
  }, [isRegister]);

  useEffect(() => {
    setError(null);
    setCanRetry(false);
    setFieldErrors({});
  }, [mode]);

  const switchAuthMode = (target: 'login' | 'register') => {
    if (target === mode) {
      return;
    }
    navigate(target === 'register' ? '/register' : '/login', {
      replace: true,
      state: location.state,
    });
  };

  const navigateAfterAuth = useCallback(
    (signedInUser: UserProfile, toastTitle: string) => {
      pushToast({
        kind: 'success',
        title: toastTitle,
        description: `Welcome, ${signedInUser.username} (${signedInUser.role}).`,
      });
      if (redirectTarget) {
        navigate(redirectTarget, { replace: true });
      } else if (signedInUser.role === 'OPERATOR' || signedInUser.role === 'ADMIN') {
        navigate('/operator', { replace: true });
      } else {
        navigate('/explore', { replace: true });
      }
    },
    [navigate, pushToast, redirectTarget],
  );

  const validateFields = (): FieldErrors => {
    const errors: FieldErrors = {};
    if (mode === 'login') {
      if (!identifier.trim()) {
        errors.identifier = 'Enter your registered email address or username.';
      }
      if (!password) {
        errors.password = 'Enter your account password.';
      }
    } else {
      if (!email.trim() || !EMAIL_PATTERN.test(email.trim())) {
        errors.email = 'Enter a valid email address (e.g. driver@voltgrid.io).';
      }
      if (username.trim().length < 3) {
        errors.username = 'Username must be at least 3 characters long.';
      }
      if (phone.trim() && phone.trim().length < 7) {
        errors.phone = 'Phone number should be at least 7 digits or left blank.';
      }
      if (password.length < 8) {
        errors.password = 'Password must be at least 8 characters long.';
      }
    }
    return errors;
  };

  const executeAuth = async () => {
    const validation = validateFields();
    setFieldErrors(validation);
    if (Object.keys(validation).length > 0) {
      return;
    }

    setError(null);
    setCanRetry(false);
    clearExpiredMessage();
    setSubmitting(true);
    try {
      if (mode === 'login') {
        try {
          if (rememberMe && identifier.trim()) {
            window.localStorage.setItem(REMEMBER_IDENTIFIER_KEY, identifier.trim());
          } else {
            window.localStorage.removeItem(REMEMBER_IDENTIFIER_KEY);
          }
        } catch {
          // Ignore storage errors
        }
      }

      const signedInUser =
        mode === 'login'
          ? await login(identifier.trim(), password)
          : await register({
              email: email.trim(),
              username: username.trim(),
              phone: phone.trim() ? phone.trim() : undefined,
              password,
              role,
            });

      navigateAfterAuth(
        signedInUser,
        mode === 'login' ? 'Signed in to VoltGrid' : 'VoltGrid account created',
      );
    } catch (err) {
      if (err instanceof BffApiError) {
        const isTransient = err.status >= 500 || err.status === 408;
        setCanRetry(isTransient);
        setError(
          isTransient
            ? `Service warming up or busy (${err.status}). Please retry in a moment. (Trace: ${err.traceId})`
            : `${err.message} (Trace: ${err.traceId})`,
        );
      } else {
        setCanRetry(true);
        setError('Unable to reach authentication service (possible cold start). Click Retry.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    await executeAuth();
  };

  const handleGoogleCredential = useCallback(
    async (credential: string) => {
      setError(null);
      setCanRetry(false);
      clearExpiredMessage();
      setGoogleSubmitting(true);
      try {
        const selectedRole =
          isRegisterRef.current && roleRef.current === 'OPERATOR' ? 'OPERATOR' : 'DRIVER';
        const signedInUser = await loginWithGoogle(credential, selectedRole);
        navigateAfterAuth(signedInUser, 'Signed in with Google');
      } catch (err) {
        if (err instanceof BffApiError) {
          setError(`${err.message} (Trace: ${err.traceId})`);
        } else {
          setError('Google authentication failed. Please try again or use email and password.');
        }
      } finally {
        setGoogleSubmitting(false);
      }
    },
    [clearExpiredMessage, loginWithGoogle, navigateAfterAuth],
  );

  useEffect(() => {
    if (!googleClientId) {
      return;
    }

    let cancelled = false;
    let attempts = 0;

    const mountGoogleButton = (): boolean => {
      const googleId = window.google?.accounts?.id;
      const container = googleOverlayRef.current;
      if (!googleId || !container) {
        return false;
      }

      googleId.initialize({
        client_id: googleClientId,
        auto_select: false,
        cancel_on_tap_outside: true,
        use_fedcm_for_prompt: true,
        callback: (response) => {
          if (response.credential) {
            void handleGoogleCredential(response.credential);
          } else {
            setError('Google did not return an ID token. Please try again.');
          }
        },
      });

      container.innerHTML = '';
      if (typeof googleId.renderButton === 'function') {
        const buttonWidth = Math.max(240, Math.min(400, container.clientWidth || 360));
        googleId.renderButton(container, {
          type: 'standard',
          theme: 'outline',
          size: 'large',
          shape: 'pill',
          text: 'continue_with',
          width: buttonWidth,
        });
      }
      if (!cancelled) {
        setGoogleReady(true);
      }
      return true;
    };

    if (mountGoogleButton()) {
      return;
    }

    const pollTimer = window.setInterval(() => {
      attempts += 1;
      if (mountGoogleButton() || attempts >= 30) {
        window.clearInterval(pollTimer);
      }
    }, 150);

    return () => {
      cancelled = true;
      window.clearInterval(pollTimer);
    };
  }, [googleClientId, handleGoogleCredential]);

  const handleGoogleSignInClick = () => {
    setError(null);
    if (!googleClientId) {
      setError(
        'Google OAuth is not configured yet (set VITE_GOOGLE_CLIENT_ID and GOOGLE_CLIENT_ID in .env).',
      );
      return;
    }

    const googleId = window.google?.accounts?.id;
    if (!googleId) {
      setError('Google Identity Services SDK is still loading. Please retry in a second.');
      return;
    }

    const renderedBtn = googleOverlayRef.current?.querySelector<HTMLElement>('[role="button"]');
    if (renderedBtn) {
      renderedBtn.click();
      return;
    }

    googleId.initialize({
      client_id: googleClientId,
      auto_select: false,
      cancel_on_tap_outside: true,
      use_fedcm_for_prompt: true,
      callback: (response) => {
        if (response.credential) {
          void handleGoogleCredential(response.credential);
        } else {
          setError('Google did not return an ID token. Please try again.');
        }
      },
    });
    // Never surface an error banner on isNotDisplayed/isSkippedMoment; FedCM account chooser opens cleanly
    googleId.prompt();
  };

  const handleForgotPassword = () => {
    pushToast({
      kind: 'info',
      title: 'Password Recovery',
      description: 'Sign in with Google or contact your VoltGrid workspace admin to reset access.',
    });
  };

  return (
    <div
      style={{
        background: 'linear-gradient(135deg, #e5f6ee 0%, #f4fbf8 55%, #dcf2e8 100%)',
      }}
      className="relative min-h-[calc(100vh-4rem)] overflow-hidden"
    >
      {/* Subtle Diagonal Mint Wave Ribbons */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute -top-24 -left-24 h-80 w-[44rem] -rotate-12 rounded-full bg-emerald-200/35 blur-3xl"
      />
      <div
        aria-hidden="true"
        className="pointer-events-none absolute right-[-8rem] -bottom-24 h-96 w-[46rem] -rotate-12 rounded-full bg-emerald-300/30 blur-3xl"
      />

      {/* Unified Persistent Two-Column Stage with Synchronized Horizontal Slide */}
      <div className="relative z-10 mx-auto flex min-h-[calc(100vh-4rem)] max-w-7xl items-center px-4 py-8 sm:px-6 lg:px-8">
        <div className="flex w-full flex-col items-center gap-8 lg:flex-row lg:gap-0">
          {/* Hero Showcase Column: sits Left (0) on Login, glides Right (+71.4286% = 5/7 width) on Register */}
          <div
            data-testid="auth-hero-column"
            data-auth-mode={mode}
            className={`w-full transition-transform duration-500 ease-[cubic-bezier(0.22,1,0.36,1)] will-change-transform lg:w-[58.3333%] ${
              isRegister ? 'lg:translate-x-[71.4286%] lg:pl-8' : 'lg:translate-x-0 lg:pr-8'
            }`}
          >
            <AuthShowcase3D mode={mode} />
          </div>

          {/* Auth Card Column: sits Right (0) on Login, glides Left (-140% = 7/5 width) on Register */}
          <div
            data-testid="auth-card-column"
            data-auth-mode={mode}
            className={`w-full transition-transform duration-500 ease-[cubic-bezier(0.22,1,0.36,1)] will-change-transform lg:w-[41.6667%] ${
              isRegister ? 'lg:-translate-x-[140%] lg:pr-4' : 'lg:translate-x-0 lg:pl-4'
            }`}
          >
            <div className="mx-auto max-w-[440px] rounded-3xl border border-white bg-white/95 p-6 shadow-[0_24px_60px_rgba(15,23,42,0.10)] backdrop-blur-md sm:p-8">
              {/* Circular Emerald Bolt + Heading (Matches Reference Proportion) */}
              <div className="flex items-center gap-3.5">
                <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-[#059669] text-white shadow-md shadow-emerald-600/25">
                  <Zap className="h-5 w-5" />
                </div>
                <div>
                  <h2 className="font-display text-xl font-extrabold tracking-tight text-[#0f172a] sm:text-2xl">
                    {isRegister ? 'Create Account' : 'Welcome Back!'}
                  </h2>
                  <p className="text-xs text-slate-500">
                    {isRegister
                      ? 'Join VoltGrid to start charging smarter'
                      : 'Sign in to continue your journey'}
                  </p>
                </div>
              </div>

              {/* Segmented Login / Register Pill Tab Switcher */}
              <div
                role="tablist"
                aria-label="Authentication mode"
                className="mt-5 grid grid-cols-2 rounded-full bg-slate-100 p-1"
              >
                <button
                  type="button"
                  role="tab"
                  aria-selected={!isRegister}
                  onClick={() => switchAuthMode('login')}
                  className={`rounded-full py-2 text-center text-xs font-bold transition-all duration-300 ${
                    !isRegister
                      ? 'bg-[#059669] text-white shadow-sm'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Login
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={isRegister}
                  onClick={() => switchAuthMode('register')}
                  className={`rounded-full py-2 text-center text-xs font-bold transition-all duration-300 ${
                    isRegister
                      ? 'bg-[#059669] text-white shadow-sm'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Register
                </button>
              </div>

              {sessionExpiredMessage && (
                <div
                  role="alert"
                  className="mt-4 flex items-start gap-2 rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs font-medium text-amber-800"
                >
                  <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
                  <span>{sessionExpiredMessage}</span>
                </div>
              )}

              {error && (
                <div
                  role="alert"
                  className="mt-4 flex items-start justify-between gap-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs font-medium text-rose-800"
                >
                  <div className="flex items-start gap-2">
                    <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
                    <span>{error}</span>
                  </div>
                  {canRetry && (
                    <button
                      type="button"
                      onClick={() => void executeAuth()}
                      disabled={submitting}
                      className="inline-flex shrink-0 items-center gap-1 rounded-lg border border-rose-300 bg-white px-2.5 py-1 text-[11px] font-bold text-rose-700 hover:bg-rose-100"
                    >
                      <RefreshCw className="h-3 w-3" />
                      Retry
                    </button>
                  )}
                </div>
              )}

              {/* Cross-fading inner form block */}
              <form
                key={`auth-form-${mode}`}
                onSubmit={handleSubmit}
                noValidate
                className="vg-fade-up mt-5 space-y-4"
              >
                {!isRegister ? (
                  <div>
                    <label
                      htmlFor="identifier"
                      className="block text-xs font-semibold text-slate-700"
                    >
                      Email Address
                    </label>
                    <div className="relative mt-1.5">
                      <Mail className="pointer-events-none absolute top-2.5 left-3.5 h-4 w-4 text-slate-400" />
                      <input
                        id="identifier"
                        type="text"
                        autoComplete="username"
                        value={identifier}
                        onChange={(e) => {
                          setIdentifier(e.target.value);
                          if (fieldErrors.identifier) {
                            setFieldErrors((prev) => ({ ...prev, identifier: undefined }));
                          }
                        }}
                        placeholder="Enter your email"
                        aria-invalid={Boolean(fieldErrors.identifier)}
                        className={`w-full rounded-xl border bg-slate-50/70 py-2.5 pr-3 pl-10 text-sm text-slate-900 transition focus:bg-white focus:outline-none ${
                          fieldErrors.identifier
                            ? 'border-rose-400 focus:border-rose-500'
                            : 'border-slate-200 focus:border-emerald-500'
                        }`}
                      />
                    </div>
                    {fieldErrors.identifier && (
                      <p className="mt-1 text-[11px] font-medium text-rose-600">
                        {fieldErrors.identifier}
                      </p>
                    )}
                  </div>
                ) : (
                  <>
                    <div className="grid gap-3 sm:grid-cols-2">
                      <div>
                        <label
                          htmlFor="username"
                          className="block text-xs font-semibold text-slate-700"
                        >
                          Username
                        </label>
                        <div className="relative mt-1">
                          <UserIcon className="pointer-events-none absolute top-2.5 left-3 h-4 w-4 text-slate-400" />
                          <input
                            id="username"
                            type="text"
                            autoComplete="username"
                            value={username}
                            onChange={(e) => {
                              setUsername(e.target.value);
                              if (fieldErrors.username) {
                                setFieldErrors((prev) => ({ ...prev, username: undefined }));
                              }
                            }}
                            aria-invalid={Boolean(fieldErrors.username)}
                            className={`w-full rounded-xl border bg-slate-50/70 py-2.5 pr-3 pl-9 text-sm text-slate-900 transition focus:bg-white focus:outline-none ${
                              fieldErrors.username
                                ? 'border-rose-400 focus:border-rose-500'
                                : 'border-slate-200 focus:border-emerald-500'
                            }`}
                          />
                        </div>
                        {fieldErrors.username && (
                          <p className="mt-1 text-[11px] font-medium text-rose-600">
                            {fieldErrors.username}
                          </p>
                        )}
                      </div>
                      <div>
                        <label
                          htmlFor="phone"
                          className="block text-xs font-semibold text-slate-700"
                        >
                          Phone <span className="font-normal text-slate-400">(optional)</span>
                        </label>
                        <div className="relative mt-1">
                          <Phone className="pointer-events-none absolute top-2.5 left-3 h-4 w-4 text-slate-400" />
                          <input
                            id="phone"
                            type="tel"
                            autoComplete="tel"
                            value={phone}
                            onChange={(e) => {
                              setPhone(e.target.value);
                              if (fieldErrors.phone) {
                                setFieldErrors((prev) => ({ ...prev, phone: undefined }));
                              }
                            }}
                            aria-invalid={Boolean(fieldErrors.phone)}
                            className={`w-full rounded-xl border bg-slate-50/70 py-2.5 pr-3 pl-9 text-sm text-slate-900 transition focus:bg-white focus:outline-none ${
                              fieldErrors.phone
                                ? 'border-rose-400 focus:border-rose-500'
                                : 'border-slate-200 focus:border-emerald-500'
                            }`}
                          />
                        </div>
                        {fieldErrors.phone && (
                          <p className="mt-1 text-[11px] font-medium text-rose-600">
                            {fieldErrors.phone}
                          </p>
                        )}
                      </div>
                    </div>

                    <div>
                      <label htmlFor="email" className="block text-xs font-semibold text-slate-700">
                        Email Address
                      </label>
                      <div className="relative mt-1">
                        <Mail className="pointer-events-none absolute top-2.5 left-3.5 h-4 w-4 text-slate-400" />
                        <input
                          id="email"
                          type="email"
                          autoComplete="email"
                          value={email}
                          onChange={(e) => {
                            setEmail(e.target.value);
                            if (fieldErrors.email) {
                              setFieldErrors((prev) => ({ ...prev, email: undefined }));
                            }
                          }}
                          placeholder="Enter your email"
                          aria-invalid={Boolean(fieldErrors.email)}
                          className={`w-full rounded-xl border bg-slate-50/70 py-2.5 pr-3 pl-10 text-sm text-slate-900 transition focus:bg-white focus:outline-none ${
                            fieldErrors.email
                              ? 'border-rose-400 focus:border-rose-500'
                              : 'border-slate-200 focus:border-emerald-500'
                          }`}
                        />
                      </div>
                      {fieldErrors.email && (
                        <p className="mt-1 text-[11px] font-medium text-rose-600">
                          {fieldErrors.email}
                        </p>
                      )}
                    </div>

                    <div>
                      <span className="block text-xs font-semibold text-slate-700">
                        Account Role
                      </span>
                      <div className="mt-1.5 grid grid-cols-2 gap-2">
                        {(['DRIVER', 'OPERATOR'] as const).map((r) => (
                          <button
                            key={r}
                            type="button"
                            onClick={() => setRole(r)}
                            className={`rounded-xl border px-3 py-2 text-xs font-bold transition ${
                              role === r
                                ? 'border-emerald-600 bg-emerald-50 text-emerald-700'
                                : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50'
                            }`}
                          >
                            {r === 'DRIVER' ? 'EV Driver' : 'Charging Operator'}
                          </button>
                        ))}
                      </div>
                    </div>
                  </>
                )}

                <div>
                  <label htmlFor="password" className="block text-xs font-semibold text-slate-700">
                    Password
                  </label>
                  <div className="relative mt-1.5">
                    <Lock className="pointer-events-none absolute top-2.5 left-3.5 h-4 w-4 text-slate-400" />
                    <input
                      id="password"
                      type={showPassword ? 'text' : 'password'}
                      autoComplete={isRegister ? 'new-password' : 'current-password'}
                      value={password}
                      onChange={(e) => {
                        setPassword(e.target.value);
                        if (fieldErrors.password) {
                          setFieldErrors((prev) => ({ ...prev, password: undefined }));
                        }
                      }}
                      placeholder="Enter your password"
                      aria-invalid={Boolean(fieldErrors.password)}
                      className={`w-full rounded-xl border bg-slate-50/70 py-2.5 pr-10 pl-10 text-sm text-slate-900 transition focus:bg-white focus:outline-none ${
                        fieldErrors.password
                          ? 'border-rose-400 focus:border-rose-500'
                          : 'border-slate-200 focus:border-emerald-500'
                      }`}
                    />
                    <button
                      type="button"
                      aria-label={showPassword ? 'Hide password' : 'Show password'}
                      onClick={() => setShowPassword((prev) => !prev)}
                      className="absolute top-2.5 right-3 text-slate-400 transition hover:text-slate-700"
                    >
                      {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                    </button>
                  </div>
                  {fieldErrors.password ? (
                    <p className="mt-1 text-[11px] font-medium text-rose-600">
                      {fieldErrors.password}
                    </p>
                  ) : (
                    isRegister && (
                      <p className="mt-1 text-[11px] text-slate-500">
                        Minimum 8 characters with letters and numbers.
                      </p>
                    )
                  )}
                </div>

                {!isRegister && (
                  <div className="flex items-center justify-between text-xs">
                    <label className="inline-flex cursor-pointer items-center gap-2 font-medium text-slate-600 select-none">
                      <input
                        type="checkbox"
                        checked={rememberMe}
                        onChange={(e) => setRememberMe(e.target.checked)}
                        className="h-3.5 w-3.5 rounded border-slate-300 text-emerald-600 focus:ring-emerald-500"
                      />
                      Remember me
                    </label>
                    <button
                      type="button"
                      onClick={handleForgotPassword}
                      className="font-semibold text-emerald-700 hover:text-emerald-800 hover:underline"
                    >
                      Forgot Password?
                    </button>
                  </div>
                )}

                <button
                  type="submit"
                  disabled={submitting || googleSubmitting}
                  className="vg-press inline-flex w-full items-center justify-center gap-2 rounded-full bg-[#059669] px-4 py-3 text-sm font-bold text-white shadow-md shadow-emerald-600/20 transition hover:bg-emerald-700 disabled:opacity-60"
                >
                  <Zap className="h-4 w-4" />
                  <span>
                    {submitting
                      ? isRegister
                        ? 'Creating Account…'
                        : 'Signing in…'
                      : isRegister
                        ? 'Create Account'
                        : 'Login'}
                  </span>
                </button>
              </form>

              {/* Divider + Single Google OAuth Pill Button */}
              <div className="relative my-5 flex items-center justify-center">
                <div className="w-full border-t border-slate-200" />
                <span className="shrink-0 bg-white px-3 text-[11px] font-medium text-slate-400">
                  or continue with
                </span>
                <div className="w-full border-t border-slate-200" />
              </div>

              <div className="relative w-full">
                <button
                  type="button"
                  onClick={handleGoogleSignInClick}
                  disabled={submitting || googleSubmitting}
                  className="vg-press inline-flex w-full items-center justify-center gap-2.5 rounded-full border border-slate-200 bg-white px-4 py-2.5 text-sm font-semibold text-slate-700 shadow-xs transition hover:border-emerald-300 hover:bg-emerald-50/40 disabled:opacity-60"
                >
                  <GoogleLogoMark />
                  <span>
                    {googleSubmitting ? 'Signing in with Google…' : 'Continue with Google'}
                  </span>
                </button>
                {googleClientId && (
                  <div
                    ref={googleOverlayRef}
                    aria-hidden="true"
                    className={`absolute inset-0 flex items-center justify-center overflow-hidden rounded-full opacity-[0.001] ${
                      submitting || googleSubmitting || !googleReady
                        ? 'pointer-events-none'
                        : 'cursor-pointer'
                    }`}
                  />
                )}
              </div>

              <p className="mt-5 text-center text-xs text-slate-500">
                {!isRegister ? (
                  <>
                    Don&apos;t have an account?{' '}
                    <button
                      type="button"
                      onClick={() => switchAuthMode('register')}
                      className="inline-flex items-center gap-0.5 font-bold text-emerald-700 hover:underline"
                    >
                      <span>Register now</span>
                      <ArrowRight className="h-3 w-3" />
                    </button>
                  </>
                ) : (
                  <>
                    Already have an account?{' '}
                    <button
                      type="button"
                      onClick={() => switchAuthMode('login')}
                      className="inline-flex items-center gap-0.5 font-bold text-emerald-700 hover:underline"
                    >
                      <span>Sign in here</span>
                      <ArrowRight className="h-3 w-3" />
                    </button>
                  </>
                )}
              </p>
            </div>
          </div>
        </div>
      </div>

      {/* Bottom-Right Tilted Glass Badge */}
      <div className="pointer-events-none fixed right-6 bottom-5 z-20 hidden rotate-[-2deg] items-center gap-2 rounded-full border border-white/85 bg-white/85 px-4 py-1.5 text-xs font-bold text-emerald-800 shadow-md backdrop-blur-md lg:inline-flex">
        <Leaf className="h-3.5 w-3.5 text-emerald-600" />
        <span>Go Green • Go Electric</span>
      </div>
    </div>
  );
}
