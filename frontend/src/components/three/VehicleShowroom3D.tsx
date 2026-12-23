import { useRef, useState } from 'react';
import { RotateCw, Zap } from 'lucide-react';
import type { VehiclePreset } from '../../api/types';

interface TiltState {
  x: number;
  y: number;
  dragging: boolean;
}

export function VehicleShowroom3D({ vehicle }: { vehicle: VehiclePreset }) {
  const stageRef = useRef<HTMLDivElement | null>(null);
  const dragOriginRef = useRef<{ x: number; y: number; baseX: number; baseY: number } | null>(null);
  const [tilt, setTilt] = useState<TiltState>({ x: 0, y: 0, dragging: false });

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    dragOriginRef.current = {
      x: e.clientX,
      y: e.clientY,
      baseX: tilt.x,
      baseY: tilt.y,
    };
    setTilt((prev) => ({ ...prev, dragging: true }));
    e.currentTarget.setPointerCapture?.(e.pointerId);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (dragOriginRef.current) {
      const dx = e.clientX - dragOriginRef.current.x;
      const dy = e.clientY - dragOriginRef.current.y;
      const nextY = Math.max(-24, Math.min(24, dragOriginRef.current.baseY + dx * 0.18));
      const nextX = Math.max(-10, Math.min(10, dragOriginRef.current.baseX - dy * 0.12));
      setTilt({ x: nextX, y: nextY, dragging: true });
      return;
    }

    const rect = stageRef.current?.getBoundingClientRect();
    if (!rect) return;
    const relX = (e.clientX - rect.left) / rect.width - 0.5;
    const relY = (e.clientY - rect.top) / rect.height - 0.5;
    setTilt({
      x: -relY * 7,
      y: relX * 14,
      dragging: false,
    });
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    if (dragOriginRef.current) {
      dragOriginRef.current = null;
      setTilt((prev) => ({ ...prev, dragging: false }));
      e.currentTarget.releasePointerCapture?.(e.pointerId);
    }
  };

  const handlePointerLeave = () => {
    if (!dragOriginRef.current) {
      setTilt({ x: 0, y: 0, dragging: false });
    }
  };

  const handleReset = () => {
    dragOriginRef.current = null;
    setTilt({ x: 0, y: 0, dragging: false });
  };

  const isTwoWheeler = vehicle.category === '2-Wheeler';

  return (
    <div
      ref={stageRef}
      data-testid="vehicle-showroom-3d"
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerUp}
      onPointerCancel={handlePointerUp}
      onPointerLeave={handlePointerLeave}
      onDoubleClick={handleReset}
      className="relative flex h-[250px] w-full cursor-grab select-none items-end justify-center overflow-hidden bg-transparent active:cursor-grabbing sm:h-[280px]"
      style={{ perspective: '1100px' }}
    >
      {/* Subtle architectural daylight studio halo behind vehicle */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute inset-x-10 top-6 h-40 rounded-full bg-gradient-to-b from-white/75 via-emerald-100/35 to-transparent blur-2xl"
      />

      {/* Interactive 3D perspective stage */}
      <div
        className={`relative flex h-full w-full items-end justify-center pb-3 ${
          tilt.dragging ? 'transition-none' : 'transition-transform duration-500 ease-out'
        }`}
        style={{
          transformStyle: 'preserve-3d',
          transform: `rotateX(${tilt.x.toFixed(2)}deg) rotateY(${tilt.y.toFixed(2)}deg)`,
        }}
      >
        {/* Glowing Emerald Circular Studio Turntable on the Showroom Floor */}
        <div
          aria-hidden="true"
          className="pointer-events-none absolute bottom-1 left-[44%] -translate-x-1/2"
          style={{
            width: '86%',
            height: '84px',
            transform: 'translateZ(-10px) rotateX(68deg)',
          }}
        >
          <div
            className="absolute -inset-2 rounded-full blur-xl"
            style={{
              background:
                'radial-gradient(ellipse at center, rgba(16,185,129,0.34) 0%, rgba(16,185,129,0.12) 52%, transparent 78%)',
            }}
          />
          <div className="absolute inset-0 rounded-full border-2 border-emerald-400/85 bg-gradient-to-b from-white/70 via-emerald-50/45 to-emerald-100/75 shadow-[0_0_28px_rgba(16,185,129,0.42),inset_0_0_18px_rgba(16,185,129,0.22)]" />
          <div className="absolute inset-3 rounded-full border border-emerald-300/80" />
          <div className="absolute inset-7 rounded-full bg-slate-900/12 blur-md" />
        </div>

        {/* Sleek VoltGrid DC Fast-Charging Pedestal on the Right Floor Plane */}
        <div
          aria-hidden="true"
          className="pointer-events-none absolute bottom-5 right-2 z-10 flex items-end sm:right-3"
          style={{ transform: 'translateZ(6px)' }}
        >
          <div className="relative flex flex-col items-center">
            {/* Pedestal base shadow on showroom floor */}
            <div className="absolute -bottom-1.5 h-3 w-16 rounded-full bg-emerald-900/20 blur-xs" />

            {/* White & emerald charging tower */}
            <div className="relative flex h-36 w-12 flex-col items-center rounded-t-2xl rounded-b-lg border border-emerald-200/80 bg-gradient-to-b from-white via-[#f7fcfa] to-[#e7f5ee] p-1.5 shadow-[0_14px_28px_-8px_rgba(6,95,70,0.24)] ring-1 ring-white/80">
              {/* Illuminated dark display bezel */}
              <div className="flex h-12 w-full flex-col items-center justify-center rounded-xl bg-slate-900 shadow-inner">
                <div className="flex h-6 w-6 items-center justify-center rounded-full bg-emerald-500/20">
                  <Zap className="h-3.5 w-3.5 fill-emerald-400 text-emerald-400" />
                </div>
              </div>
              {/* Status LED strip */}
              <div className="mt-2 h-1.5 w-6 rounded-full bg-emerald-400 shadow-[0_0_8px_#10b981]" />
              {/* Holster port */}
              <div className="mt-2.5 flex h-5 w-5 items-center justify-center rounded-full border border-emerald-200 bg-white shadow-2xs">
                <div className="h-2 w-2 rounded-full bg-emerald-500" />
              </div>
              <div className="mt-auto mb-1 text-[7px] font-extrabold tracking-widest text-slate-400 uppercase">
                VOLT
              </div>
            </div>
            {/* Pedestal plinth */}
            <div className="h-2 w-14 rounded-b-md border-x border-b border-emerald-200/90 bg-white/95 shadow-xs" />
          </div>
        </div>

        {/* Live Animated Charging Cable Connecting Pedestal Holster -> Vehicle Charge Port */}
        <svg
          aria-hidden="true"
          viewBox="0 0 380 220"
          className="pointer-events-none absolute inset-0 z-20 h-full w-full overflow-visible"
          fill="none"
          preserveAspectRatio="none"
        >
          {/* Subtle floor drop shadow under the cable loop */}
          <path
            d="M 332 152 C 312 198, 286 206, 244 134"
            stroke="rgba(15, 23, 42, 0.14)"
            strokeWidth="6"
            strokeLinecap="round"
            transform="translate(0, 6)"
          />
          {/* Outer dark rubber cable */}
          <path
            d="M 332 152 C 312 198, 286 206, 244 134"
            stroke="#0f172a"
            strokeWidth="4.4"
            strokeLinecap="round"
          />
          {/* Specular cable highlight */}
          <path
            d="M 332 152 C 312 198, 286 206, 244 134"
            stroke="#475569"
            strokeWidth="1.2"
            strokeLinecap="round"
          />
          {/* Animated emerald energy pulse flowing into the vehicle */}
          <path
            d="M 332 152 C 312 198, 286 206, 244 134"
            stroke="#34d399"
            strokeWidth="2.2"
            strokeLinecap="round"
            strokeDasharray="10 14"
          >
            <animate
              attributeName="stroke-dashoffset"
              from="48"
              to="0"
              dur="1.2s"
              repeatCount="indefinite"
            />
          </path>
          {/* Glowing CCS2/charging plug coupler latched at vehicle port */}
          <circle cx="244" cy="134" r="5" fill="#0f172a" />
          <circle cx="244" cy="134" r="3" fill="#10b981" />
        </svg>

        {/* Grounded Transparent PNG Vehicle Cutout Standing Directly on the Turntable */}
        <div
          key={vehicle.id}
          className="relative z-10 mr-10 flex w-full items-end justify-center bg-transparent transition-all duration-300 sm:mr-14"
          style={{ transform: 'translateZ(22px)' }}
        >
          <img
            src={vehicle.imageUrl}
            alt={`${vehicle.make} ${vehicle.model} studio view`}
            className={`w-auto bg-transparent object-contain drop-shadow-[0_14px_18px_rgba(6,95,70,0.18)] transition-transform duration-500 ${
              isTwoWheeler ? 'h-44 max-w-[260px] sm:h-48' : 'h-44 max-w-[310px] sm:h-52'
            }`}
            loading="eager"
          />
        </div>
      </div>

      {/* Subtle top-right 3D orbit cue */}
      <button
        type="button"
        onClick={handleReset}
        title="Drag to tilt in 3D • Click to reset angle"
        className="absolute right-1 top-1 z-30 inline-flex items-center gap-1 rounded-full border border-emerald-200/80 bg-white/80 px-2.5 py-1 text-[11px] font-semibold text-slate-600 shadow-2xs backdrop-blur-xs transition hover:border-emerald-300 hover:bg-white hover:text-emerald-700"
      >
        <RotateCw className="h-3 w-3 text-emerald-600" />
        <span>3D Studio</span>
      </button>
    </div>
  );
}
