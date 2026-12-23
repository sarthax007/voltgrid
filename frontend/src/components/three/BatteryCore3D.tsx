import { useMemo, useRef } from 'react';
import { Canvas, useFrame } from '@react-three/fiber';
import * as THREE from 'three';
import { WebGLGuard } from './WebGLGuard';

const PARTICLE_COUNT = 16;

function RotatingEnergyCore({ powerKw, socPercent }: { powerKw: number; socPercent: number }) {
  const groupRef = useRef<THREE.Group>(null);
  const outerRef = useRef<THREE.Mesh>(null);
  const innerRef = useRef<THREE.Mesh>(null);
  const particlesRef = useRef<THREE.Group>(null);
  const speed = Math.max(0.4, Math.min(3.0, powerKw / 35));

  const particleSeeds = useMemo(
    () =>
      Array.from({ length: PARTICLE_COUNT }, (_, idx) => ({
        angle: (idx / PARTICLE_COUNT) * Math.PI * 2,
        radiusOffset: (idx % 3) * 0.16,
        yOffset: ((idx % 4) - 1.5) * 0.18,
      })),
    [],
  );

  useFrame((state) => {
    const t = state.clock.getElapsedTime();
    if (groupRef.current) {
      groupRef.current.position.y = Math.sin(t * 1.4) * 0.05;
    }
    if (outerRef.current) {
      outerRef.current.rotation.z = t * speed * 0.45;
      outerRef.current.rotation.x = Math.sin(t * 0.5) * 0.22;
    }
    if (innerRef.current) {
      innerRef.current.rotation.y = -t * speed * 0.75;
      const scale = 0.86 + Math.sin(t * 2.1) * 0.04;
      innerRef.current.scale.set(scale, scale, scale);
    }
    if (particlesRef.current) {
      particlesRef.current.children.forEach((child, idx) => {
        const seed = particleSeeds[idx];
        const phase = t * speed * 1.2 + seed.angle;
        const radial = 1.05 + Math.sin(phase * 1.5) * 0.2 + seed.radiusOffset;
        child.position.set(
          Math.cos(phase) * radial,
          Math.sin(phase * 0.8) * 0.34 + seed.yOffset,
          Math.sin(phase) * radial,
        );
      });
    }
  });

  const coreColor = socPercent >= 80 ? '#059669' : '#0284c7';

  return (
    <group>
      {/* Soft porcelain contact shadow beneath floating energy core */}
      <mesh rotation={[-Math.PI / 2, 0, 0]} position={[0, -1.45, 0]}>
        <circleGeometry args={[1.35, 36]} />
        <meshBasicMaterial color="#94a3b8" transparent opacity={0.18} />
      </mesh>
      <group ref={groupRef}>
        <mesh ref={outerRef}>
          <torusGeometry args={[1.25, 0.08, 20, 64]} />
          <meshStandardMaterial color="#059669" emissive="#059669" emissiveIntensity={0.85} />
        </mesh>
        <mesh ref={innerRef}>
          <icosahedronGeometry args={[0.72, 1]} />
          <meshStandardMaterial
            color={coreColor}
            emissive={coreColor}
            emissiveIntensity={1.05}
            wireframe
          />
        </mesh>
        <group ref={particlesRef}>
          {particleSeeds.map((seed, idx) => (
            <mesh key={seed.angle}>
              <sphereGeometry args={[idx % 2 === 0 ? 0.055 : 0.04, 12, 12]} />
              <meshStandardMaterial
                color={idx % 2 === 0 ? '#10b981' : '#38bdf8'}
                emissive={idx % 2 === 0 ? '#10b981' : '#0284c7'}
                emissiveIntensity={1.45}
              />
            </mesh>
          ))}
        </group>
      </group>
    </group>
  );
}

function BatteryCoreFallback({ powerKw, socPercent }: { powerKw: number; socPercent: number }) {
  return (
    <div
      data-testid="battery-core-fallback"
      className="vg-studio-bg flex h-56 w-full flex-col items-center justify-center rounded-2xl border border-sky-100 p-6"
    >
      <div className="relative flex h-32 w-32 items-center justify-center rounded-full border-4 border-emerald-500/80 bg-white shadow-lg">
        <div className="text-center">
          <div className="font-mono-num text-2xl font-extrabold text-slate-900">{socPercent}%</div>
          <div className="font-mono-num text-xs font-semibold text-sky-600">
            {powerKw.toFixed(1)} kW
          </div>
        </div>
      </div>
      <span className="mt-3 text-xs font-semibold tracking-wider text-slate-500 uppercase">
        Live Energy Core Telemetry
      </span>
    </div>
  );
}

export function BatteryCore3D({ powerKw, socPercent }: { powerKw: number; socPercent: number }) {
  return (
    <WebGLGuard fallback={<BatteryCoreFallback powerKw={powerKw} socPercent={socPercent} />}>
      <div className="vg-studio-bg h-60 w-full overflow-hidden rounded-2xl border border-sky-100">
        <Canvas camera={{ position: [0, 0.25, 4.0], fov: 42 }}>
          <hemisphereLight args={['#ffffff', '#cbd5e1', 0.85]} />
          <ambientLight intensity={0.6} />
          <pointLight position={[3, 3, 3]} intensity={1.3} color="#0284c7" />
          <pointLight position={[-3, -2, 2]} intensity={0.9} color="#059669" />
          <RotatingEnergyCore powerKw={powerKw} socPercent={socPercent} />
        </Canvas>
      </div>
    </WebGLGuard>
  );
}
