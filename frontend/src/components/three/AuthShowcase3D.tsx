import { useState, type MouseEvent } from 'react';
import { BadgeIndianRupee, Leaf, MapPin, Route, Users, Zap } from 'lucide-react';

export function AuthShowcase3D({ mode = 'login' }: { mode?: 'login' | 'register' }) {
  const [tilt, setTilt] = useState({ x: 0, y: 0 });
  const isLogin = mode === 'login';

  const handleMouseMove = (event: MouseEvent<HTMLDivElement>) => {
    const rect = event.currentTarget.getBoundingClientRect();
    if (!rect.width || !rect.height) {
      return;
    }
    const normX = (event.clientX - rect.left) / rect.width - 0.5;
    const normY = (event.clientY - rect.top) / rect.height - 0.5;
    setTilt({
      x: Number((normY * -3.5).toFixed(2)),
      y: Number((normX * 4.5).toFixed(2)),
    });
  };

  const resetTilt = () => {
    setTilt({ x: 0, y: 0 });
  };

  return (
    <div data-testid="auth-studio-showcase" className="relative space-y-5">
      {/* Mode cross-fade copy header */}
      <div key={`hero-copy-${mode}`} className="vg-fade-up space-y-4 transition-all duration-300">
        {/* Top Pill Badge */}
        <div className="inline-flex items-center gap-2 rounded-full border border-emerald-200/80 bg-white/85 px-3.5 py-1.5 text-xs font-semibold text-slate-700 shadow-xs backdrop-blur-md">
          <Zap className="h-3.5 w-3.5 text-emerald-600" />
          <span>India&apos;s Smart EV Charging Network</span>
          <span className="h-1.5 w-1.5 rounded-full bg-emerald-500" />
        </div>

        {/* Two-Tone Display Heading */}
        <div className="space-y-2.5">
          <h1 className="font-display text-4xl leading-[1.06] font-extrabold tracking-tight text-[#0f172a] sm:text-5xl">
            {isLogin ? (
              <>
                <span className="block">Charge Smarter</span>
                <span className="block text-[#059669]">Travel Further</span>
              </>
            ) : (
              <>
                <span className="block">Join India&apos;s</span>
                <span className="block text-[#059669]">Fastest EV Grid</span>
              </>
            )}
          </h1>
          <p className="max-w-lg text-sm leading-relaxed text-slate-600 sm:text-base">
            {isLogin
              ? 'Find the nearest EV charging stations, compare live prices, and plan your journey across every CPO — all in one place.'
              : 'Create your unified VoltGrid driver or operator account to reserve fast bays atomically and track live kW/kWh telemetry.'}
          </p>
        </div>

        {/* 3 Compact Feature Badges Matching Reference Proportions */}
        <div className="flex flex-wrap items-center gap-4 pt-0.5 sm:gap-6">
          <div className="vg-press flex flex-col items-center gap-1.5 text-center">
            <span className="flex h-10 w-10 items-center justify-center rounded-2xl border border-emerald-200/80 bg-emerald-500/15 text-emerald-600 shadow-2xs">
              <Zap className="h-4.5 w-4.5" />
            </span>
            <span className="text-[11px] leading-tight font-semibold text-slate-700">
              Real-Time
              <br />
              Availability
            </span>
          </div>

          <div className="vg-press flex flex-col items-center gap-1.5 text-center">
            <span className="flex h-10 w-10 items-center justify-center rounded-2xl border border-emerald-200/80 bg-emerald-500/15 text-emerald-600 shadow-2xs">
              <BadgeIndianRupee className="h-4.5 w-4.5" />
            </span>
            <span className="text-[11px] leading-tight font-semibold text-slate-700">
              Compare
              <br />
              Prices
            </span>
          </div>

          <div className="vg-press flex flex-col items-center gap-1.5 text-center">
            <span className="flex h-10 w-10 items-center justify-center rounded-2xl border border-emerald-200/80 bg-emerald-500/15 text-emerald-600 shadow-2xs">
              <Route className="h-4.5 w-4.5" />
            </span>
            <span className="text-[11px] leading-tight font-semibold text-slate-700">
              Plan Your
              <br />
              Route
            </span>
          </div>
        </div>
      </div>

      {/* Seamlessly Blended EV + Charger Hero Stage with Glowing Route Pins */}
      <div
        onMouseMove={handleMouseMove}
        onMouseLeave={resetTilt}
        className="group relative overflow-visible py-1"
      >
        {/* Subtle Glowing Route Map Arc & Pins Backdrop */}
        <svg
          aria-hidden="true"
          className="pointer-events-none absolute -top-8 right-0 h-[120%] w-full opacity-70"
          viewBox="0 0 640 320"
          preserveAspectRatio="none"
        >
          <path
            d="M40 245 Q 190 190, 320 225 T 615 110"
            fill="none"
            stroke="#10b981"
            strokeWidth="2.5"
            strokeDasharray="6 6"
            opacity="0.5"
          />
          <path
            d="M120 75 Q 280 140, 410 105 T 600 220"
            fill="none"
            stroke="#34d399"
            strokeWidth="1.8"
            opacity="0.35"
          />
          <circle cx="470" cy="185" r="88" fill="#10b981" opacity="0.16" />
        </svg>

        {/* Floating White Pill Card above Scene */}
        <div className="vg-float-subtle absolute -top-5 right-6 z-20 inline-flex rotate-[-1.5deg] items-center gap-2 rounded-2xl border border-white bg-white/95 px-3.5 py-2 text-xs font-bold text-slate-800 shadow-lg backdrop-blur-md">
          <span className="flex h-6 w-6 items-center justify-center rounded-full bg-emerald-100 text-emerald-600">
            <MapPin className="h-3.5 w-3.5" />
          </span>
          <span>Find Stations Near You</span>
        </div>

        {/* Floating Green Map Pins */}
        <div className="vg-float-subtle vg-stagger-2 absolute top-8 right-12 z-20 flex h-8 w-8 items-center justify-center rounded-full border-2 border-white bg-emerald-600 text-white shadow-md">
          <MapPin className="h-4 w-4" />
        </div>
        <div className="vg-float-subtle vg-stagger-1 absolute top-20 left-[44%] z-20 flex h-7 w-7 items-center justify-center rounded-full border-2 border-white bg-emerald-500 text-white shadow-md">
          <MapPin className="h-3.5 w-3.5" />
        </div>

        {/* Soft Radial-Masked EV Visual Blending Into Mint Canvas */}
        <div
          className="relative overflow-hidden rounded-3xl transition-transform duration-300 ease-out"
          style={{
            transform: `perspective(950px) rotateX(${tilt.x}deg) rotateY(${tilt.y}deg)`,
          }}
        >
          <div className="pointer-events-none absolute right-10 bottom-2 h-28 w-52 rounded-full bg-emerald-400/25 blur-2xl" />
          <img
            src={isLogin ? '/auth/login-ev-hero.png' : '/auth/register-ev-hero.png'}
            alt={
              isLogin
                ? 'Sleek white electric sedan charging at a glowing emerald DC fast charger pedestal'
                : 'Sleek white electric SUV parked at a modern solar-canopy fast-charging hub'
            }
            className="h-56 w-full rounded-3xl object-cover object-center transition-all duration-500 [mask-image:radial-gradient(ellipse_94%_90%_at_50%_54%,black_66%,transparent_100%)] group-hover:scale-[1.02] sm:h-64"
          />
        </div>
      </div>

      {/* Bottom Glassmorphism Platform Metrics Bar */}
      <div className="grid grid-cols-3 gap-2 rounded-2xl border border-white/85 bg-white/80 p-3 shadow-sm backdrop-blur-md sm:gap-3 sm:px-4 sm:py-3.5">
        <div className="flex items-center gap-2.5">
          <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-emerald-100/90 text-emerald-700">
            <Zap className="h-4 w-4" />
          </span>
          <div className="min-w-0">
            <div className="font-mono-num text-sm font-extrabold text-slate-900 sm:text-base">
              10K+
            </div>
            <div className="truncate text-[11px] font-medium text-slate-600">Charging Stations</div>
          </div>
        </div>

        <div className="flex items-center gap-2.5 border-x border-emerald-100 px-2 sm:px-3">
          <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-emerald-100/90 text-emerald-700">
            <Users className="h-4 w-4" />
          </span>
          <div className="min-w-0">
            <div className="font-mono-num text-sm font-extrabold text-slate-900 sm:text-base">
              1M+
            </div>
            <div className="truncate text-[11px] font-medium text-slate-600">Happy EV Drivers</div>
          </div>
        </div>

        <div className="flex items-center gap-2.5">
          <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-emerald-100/90 text-emerald-700">
            <Leaf className="h-4 w-4" />
          </span>
          <div className="min-w-0">
            <div className="font-mono-num text-sm font-extrabold text-slate-900 sm:text-base">
              50%
            </div>
            <div className="truncate text-[11px] font-medium text-slate-600">
              Lower Carbon Footprint
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
