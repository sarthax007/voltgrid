import { useEffect, useMemo, useRef, useState } from 'react';
import { Canvas, useFrame, useThree } from '@react-three/fiber';
import { Camera } from 'lucide-react';
import * as THREE from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import type { ChargerDetailItem } from '../../api/types';
import { WebGLGuard } from './WebGLGuard';

type CameraPreset = 'overview' | `bay-${number}`;

function statusColor(status: string): string {
  switch (status.toUpperCase()) {
    case 'AVAILABLE':
      return '#059669';
    case 'CHARGING':
      return '#0284c7';
    case 'OCCUPIED':
    case 'IN_USE':
      return '#d97706';
    case 'FAULTED':
    case 'OUT_OF_SERVICE':
    case 'OFFLINE':
      return '#e11d48';
    default:
      return '#64748b';
  }
}

function createRoundedColumnShape(w: number, h: number, r: number): THREE.Shape {
  const shape = new THREE.Shape();
  const hw = w / 2;
  const hh = h / 2;
  shape.moveTo(-hw + r, -hh);
  shape.lineTo(hw - r, -hh);
  shape.quadraticCurveTo(hw, -hh, hw, -hh + r);
  shape.lineTo(hw, hh - r);
  shape.quadraticCurveTo(hw, hh, hw - r, hh);
  shape.lineTo(-hw + r, hh);
  shape.quadraticCurveTo(-hw, hh, -hw, hh - r);
  shape.lineTo(-hw, -hh + r);
  shape.quadraticCurveTo(-hw, -hh, -hw + r, -hh);
  return shape;
}

function createAsphaltTexture(): THREE.CanvasTexture | null {
  if (typeof document === 'undefined') {
    return null;
  }
  const canvas = document.createElement('canvas');
  canvas.width = 256;
  canvas.height = 256;
  const ctx = canvas.getContext('2d');
  if (!ctx) {
    return null;
  }
  ctx.fillStyle = '#334155';
  ctx.fillRect(0, 0, 256, 256);
  for (let i = 0; i < 1800; i++) {
    const x = (i * 73) % 256;
    const y = (i * 137) % 256;
    const shade = i % 3 === 0 ? '#475569' : i % 3 === 1 ? '#1e293b' : '#3f4d63';
    ctx.fillStyle = shade;
    ctx.fillRect(x, y, 2, 2);
  }
  const tex = new THREE.CanvasTexture(canvas);
  tex.wrapS = THREE.RepeatWrapping;
  tex.wrapT = THREE.RepeatWrapping;
  tex.repeat.set(5, 4);
  return tex;
}

function createSolarPanelTexture(): THREE.CanvasTexture | null {
  if (typeof document === 'undefined') {
    return null;
  }
  const canvas = document.createElement('canvas');
  canvas.width = 256;
  canvas.height = 256;
  const ctx = canvas.getContext('2d');
  if (!ctx) {
    return null;
  }
  ctx.fillStyle = '#0f172a';
  ctx.fillRect(0, 0, 256, 256);
  ctx.strokeStyle = '#38bdf8';
  ctx.lineWidth = 2;
  for (let x = 0; x <= 256; x += 32) {
    ctx.beginPath();
    ctx.moveTo(x, 0);
    ctx.lineTo(x, 256);
    ctx.stroke();
  }
  for (let y = 0; y <= 256; y += 64) {
    ctx.beginPath();
    ctx.moveTo(0, y);
    ctx.lineTo(256, y);
    ctx.stroke();
  }
  const tex = new THREE.CanvasTexture(canvas);
  tex.wrapS = THREE.RepeatWrapping;
  tex.wrapT = THREE.RepeatWrapping;
  tex.repeat.set(4, 2);
  return tex;
}

function OrbitCameraRig({
  targetX,
  preset,
  bayCount,
}: {
  targetX: number;
  preset: CameraPreset;
  bayCount: number;
}) {
  const { camera, gl } = useThree();
  const controlsRef = useRef<OrbitControls | null>(null);
  const animatingRef = useRef<boolean>(true);

  const targetVec = useMemo(() => {
    if (preset === 'overview') {
      return new THREE.Vector3(0, 0.2, 0.65);
    }
    return new THREE.Vector3(targetX, 0.15, 0.75);
  }, [preset, targetX]);

  const desiredPos = useMemo(() => {
    if (preset === 'overview') {
      const span = Math.max(5.6, bayCount * 1.45 + 2.4);
      return new THREE.Vector3(0.8, 2.35, span);
    }
    return new THREE.Vector3(targetX + 1.45, 1.45, 4.15);
  }, [preset, targetX, bayCount]);

  useEffect(() => {
    const controls = new OrbitControls(camera, gl.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.08;
    controls.maxPolarAngle = Math.PI / 2.08;
    controls.minDistance = 2.4;
    controls.maxDistance = 13.5;
    controls.target.copy(targetVec);
    controls.update();

    const stopAutoCamera = () => {
      animatingRef.current = false;
    };
    controls.addEventListener('start', stopAutoCamera);
    controlsRef.current = controls;

    return () => {
      controls.removeEventListener('start', stopAutoCamera);
      controls.dispose();
      controlsRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [camera, gl]);

  useEffect(() => {
    animatingRef.current = true;
  }, [preset, targetX]);

  useFrame((_, delta) => {
    const controls = controlsRef.current;
    if (!controls) {
      return;
    }
    if (animatingRef.current) {
      const lerpFactor = 1 - Math.exp(-delta * 5.5);
      camera.position.lerp(desiredPos, lerpFactor);
      controls.target.lerp(targetVec, lerpFactor);
      if (
        camera.position.distanceTo(desiredPos) < 0.03 &&
        controls.target.distanceTo(targetVec) < 0.03
      ) {
        animatingRef.current = false;
      }
    }
    controls.update();
  });

  return null;
}

function SafetyBollard({ position }: { position: [number, number, number] }) {
  return (
    <group position={position}>
      <mesh position={[0, 0.25, 0]}>
        <cylinderGeometry args={[0.045, 0.048, 0.56, 16]} />
        <meshStandardMaterial color="#facc15" metalness={0.35} roughness={0.35} />
      </mesh>
      <mesh position={[0, 0.42, 0]}>
        <cylinderGeometry args={[0.047, 0.047, 0.08, 16]} />
        <meshStandardMaterial color="#0f172a" roughness={0.45} />
      </mesh>
      <mesh position={[0, 0.24, 0]}>
        <cylinderGeometry args={[0.047, 0.047, 0.06, 16]} />
        <meshStandardMaterial color="#0f172a" roughness={0.45} />
      </mesh>
    </group>
  );
}

/**
 * Animated energy pulse orbs flowing along a CatmullRomCurve3 charging umbilical
 * from the active charger pedestal into the parked EV charge port.
 */
function EnergyFlowUmbilical({
  positionX,
  accentColor,
}: {
  positionX: number;
  accentColor: string;
}) {
  const orbRefs = useRef<Array<THREE.Mesh | null>>([null, null, null, null]);

  const { curve, cableGeometry } = useMemo(() => {
    const c = new THREE.CatmullRomCurve3([
      new THREE.Vector3(-0.27, 0.24, 0.04),
      new THREE.Vector3(-0.56, -0.04, 0.34),
      new THREE.Vector3(-0.58, -0.34, 0.66),
      new THREE.Vector3(-0.47, -0.44, 0.95),
    ]);
    return {
      curve: c,
      cableGeometry: new THREE.TubeGeometry(c, 28, 0.02, 10, false),
    };
  }, []);

  useEffect(() => {
    return () => {
      cableGeometry.dispose();
    };
  }, [cableGeometry]);

  useFrame((state) => {
    const tBase = state.clock.getElapsedTime() * 0.55;
    orbRefs.current.forEach((orb, idx) => {
      if (!orb) {
        return;
      }
      const u = (tBase + idx * 0.25) % 1;
      const point = curve.getPointAt(u);
      orb.position.copy(point);
      const pulseScale = 0.85 + Math.sin(state.clock.getElapsedTime() * 6 + idx) * 0.2;
      orb.scale.setScalar(pulseScale);
    });
  });

  return (
    <group position={[positionX, 0, 0]}>
      <mesh geometry={cableGeometry}>
        <meshStandardMaterial color="#0f172a" roughness={0.45} />
      </mesh>
      {[0, 1, 2, 3].map((idx) => (
        <mesh
          key={idx}
          ref={(el) => {
            orbRefs.current[idx] = el;
          }}
        >
          <sphereGeometry args={[0.036, 12, 12]} />
          <meshStandardMaterial
            color={accentColor}
            emissive={accentColor}
            emissiveIntensity={2.0}
          />
        </mesh>
      ))}
    </group>
  );
}

/**
 * Stylized 3D EV silhouette that smoothly glides between bays with wheel rotation synced
 * to motion, subtle idle suspension breathing, and responsive LED light transitions.
 */
function AnimatedEvCar({
  targetX,
  accentColor,
  customModelUrl,
}: {
  targetX: number;
  accentColor: string;
  customModelUrl?: string;
}) {
  const [loadedModel, setLoadedModel] = useState<THREE.Group | null>(null);
  const rootRef = useRef<THREE.Group>(null);
  const bodyRef = useRef<THREE.Group>(null);
  const wheelRefs = useRef<Array<THREE.Group | null>>([null, null, null, null]);
  const drlMatRef = useRef<THREE.MeshStandardMaterial>(null);
  const currentXRef = useRef<number>(targetX);

  useEffect(() => {
    if (!customModelUrl) {
      setLoadedModel(null);
      return;
    }
    let cancelled = false;
    const loader = new GLTFLoader();
    loader.load(
      customModelUrl,
      (gltf) => {
        if (!cancelled) {
          setLoadedModel(gltf.scene);
        }
      },
      undefined,
      () => {
        if (!cancelled) {
          setLoadedModel(null);
        }
      },
    );
    return () => {
      cancelled = true;
    };
  }, [customModelUrl]);

  useFrame((state, delta) => {
    const t = state.clock.getElapsedTime();
    const lerp = 1 - Math.exp(-delta * 4.8);
    const nextX = THREE.MathUtils.lerp(currentXRef.current, targetX, lerp);
    const dx = nextX - currentXRef.current;
    currentXRef.current = nextX;

    if (rootRef.current) {
      rootRef.current.position.x = nextX;
    }
    // Gentle EV suspension breathing + rolling tilt on bay transitions
    if (bodyRef.current) {
      bodyRef.current.position.y = Math.sin(t * 2.4) * 0.007;
      bodyRef.current.rotation.z = THREE.MathUtils.clamp(-dx * 0.55, -0.04, 0.04);
    }
    // Sync wheel rotation proportional to bay glide delta
    wheelRefs.current.forEach((wheel) => {
      if (wheel) {
        wheel.rotation.y += dx * 6.0;
      }
    });
    if (drlMatRef.current) {
      const moving = Math.abs(targetX - nextX) > 0.05;
      drlMatRef.current.emissiveIntensity = moving ? 1.85 : 1.15 + Math.sin(t * 3.0) * 0.25;
    }
  });

  if (loadedModel) {
    return (
      <group ref={rootRef} position={[targetX, 0, 0]}>
        <primitive object={loadedModel} position={[0, -0.84, 1.5]} scale={0.72} />
      </group>
    );
  }

  const wheelPositions: Array<[number, number, number]> = [
    [-0.45, -0.68, 1.02],
    [0.45, -0.68, 1.02],
    [-0.45, -0.68, 2.02],
    [0.45, -0.68, 2.02],
  ];

  return (
    <group ref={rootRef} position={[targetX, 0, 0]}>
      {/* Underbody contact shadow */}
      <mesh rotation={[-Math.PI / 2, 0, 0]} position={[0, -0.83, 1.52]}>
        <planeGeometry args={[1.18, 1.88]} />
        <meshBasicMaterial color="#0f172a" transparent opacity={0.34} />
      </mesh>

      <group ref={bodyRef}>
        {/* Lower aero splitter skirt */}
        <mesh position={[0, -0.65, 1.52]}>
          <boxGeometry args={[0.96, 0.08, 1.78]} />
          <meshStandardMaterial color="#0f172a" metalness={0.35} roughness={0.45} />
        </mesh>

        {/* Sculpted porcelain-silver EV lower body */}
        <mesh position={[0, -0.49, 1.52]}>
          <boxGeometry args={[0.94, 0.28, 1.74]} />
          <meshStandardMaterial color="#f1f5f9" metalness={0.45} roughness={0.22} />
        </mesh>

        {/* Tinted panoramic cabin greenhouse */}
        <mesh position={[0, -0.27, 1.58]}>
          <boxGeometry args={[0.8, 0.2, 1.04]} />
          <meshStandardMaterial color="#1e293b" metalness={0.85} roughness={0.14} />
        </mesh>

        {/* Roofline silver cap */}
        <mesh position={[0, -0.16, 1.6]}>
          <boxGeometry args={[0.74, 0.03, 0.88]} />
          <meshStandardMaterial color="#e2e8f0" metalness={0.5} roughness={0.22} />
        </mesh>

        {/* Front LED DRL light bar */}
        <mesh position={[0, -0.46, 0.645]}>
          <boxGeometry args={[0.78, 0.035, 0.02]} />
          <meshStandardMaterial
            ref={drlMatRef}
            color="#e0f2fe"
            emissive="#e0f2fe"
            emissiveIntensity={1.25}
          />
        </mesh>

        {/* Side EV charge port indicator */}
        <mesh position={[-0.475, -0.44, 0.95]}>
          <boxGeometry args={[0.015, 0.045, 0.12]} />
          <meshStandardMaterial
            color={accentColor}
            emissive={accentColor}
            emissiveIntensity={1.45}
          />
        </mesh>

        {/* Rear crimson LED tail light bar */}
        <mesh position={[0, -0.44, 2.395]}>
          <boxGeometry args={[0.78, 0.035, 0.02]} />
          <meshStandardMaterial color="#f43f5e" emissive="#f43f5e" emissiveIntensity={0.95} />
        </mesh>
      </group>

      {/* Alloy Wheels + Dark Tires */}
      {wheelPositions.map(([wx, wy, wz], idx) => (
        <group
          key={idx}
          ref={(el) => {
            wheelRefs.current[idx] = el;
          }}
          position={[wx, wy, wz]}
          rotation={[0, 0, Math.PI / 2]}
        >
          <mesh>
            <cylinderGeometry args={[0.16, 0.16, 0.1, 20]} />
            <meshStandardMaterial color="#0f172a" roughness={0.75} />
          </mesh>
          <mesh>
            <cylinderGeometry args={[0.1, 0.1, 0.105, 16]} />
            <meshStandardMaterial color="#cbd5e1" metalness={0.8} roughness={0.22} />
          </mesh>
        </group>
      ))}
    </group>
  );
}

function ChargerPedestal({
  charger,
  positionX,
  selected,
  onSelect,
}: {
  charger: ChargerDetailItem;
  positionX: number;
  selected: boolean;
  onSelect: (id: number) => void;
}) {
  const frontLedRef = useRef<THREE.Mesh>(null);
  const sideLedLeftRef = useRef<THREE.Mesh>(null);
  const sideLedRightRef = useRef<THREE.Mesh>(null);
  const fanRef = useRef<THREE.Group>(null);
  const pulseRingRef = useRef<THREE.Mesh>(null);
  const hmiBarsRef = useRef<Array<THREE.Mesh | null>>([null, null, null]);
  const color = statusColor(charger.liveAvailabilityStatus);
  const isCharging = charger.liveAvailabilityStatus.toUpperCase() === 'CHARGING';

  const bodyGeometry = useMemo(() => {
    const shape = createRoundedColumnShape(0.46, 1.48, 0.07);
    const geom = new THREE.ExtrudeGeometry(shape, {
      depth: 0.26,
      bevelEnabled: true,
      bevelThickness: 0.035,
      bevelSize: 0.035,
      bevelSegments: 4,
    });
    geom.center();
    return geom;
  }, []);

  const leftCableGeometry = useMemo(() => {
    const curve = new THREE.CatmullRomCurve3([
      new THREE.Vector3(-0.27, 0.24, 0.02),
      new THREE.Vector3(-0.36, -0.08, 0.08),
      new THREE.Vector3(-0.34, -0.45, 0.04),
      new THREE.Vector3(-0.28, -0.25, 0.1),
    ]);
    return new THREE.TubeGeometry(curve, 20, 0.018, 8, false);
  }, []);

  const rightCableGeometry = useMemo(() => {
    const curve = new THREE.CatmullRomCurve3([
      new THREE.Vector3(0.27, 0.24, 0.02),
      new THREE.Vector3(0.36, -0.08, 0.08),
      new THREE.Vector3(0.34, -0.45, 0.04),
      new THREE.Vector3(0.28, -0.25, 0.1),
    ]);
    return new THREE.TubeGeometry(curve, 20, 0.018, 8, false);
  }, []);

  useEffect(() => {
    return () => {
      bodyGeometry.dispose();
      leftCableGeometry.dispose();
      rightCableGeometry.dispose();
    };
  }, [bodyGeometry, leftCableGeometry, rightCableGeometry]);

  useFrame((state, delta) => {
    const t = state.clock.getElapsedTime();
    const pulse = isCharging || selected ? 1.05 + Math.sin(t * 4.2) * 0.5 : 0.95;
    [frontLedRef.current, sideLedLeftRef.current, sideLedRightRef.current].forEach((mesh) => {
      if (mesh) {
        (mesh.material as THREE.MeshStandardMaterial).emissiveIntensity = selected
          ? pulse + 0.4
          : pulse;
      }
    });
    if (fanRef.current) {
      fanRef.current.rotation.z += delta * (isCharging || selected ? 8.0 : 2.2);
    }
    if (pulseRingRef.current) {
      const wave = 1.0 + Math.sin(t * 3.0) * 0.12;
      pulseRingRef.current.scale.set(wave, wave, 1);
      (pulseRingRef.current.material as THREE.MeshStandardMaterial).emissiveIntensity =
        0.75 + Math.sin(t * 3.0) * 0.35;
    }
    hmiBarsRef.current.forEach((bar, i) => {
      if (bar) {
        const s = 0.45 + Math.abs(Math.sin(t * (2.6 + i * 0.7) + i)) * 0.85;
        bar.scale.y = s;
      }
    });
  });

  return (
    <group
      position={[positionX, 0, 0]}
      onClick={(e) => {
        e.stopPropagation();
        onSelect(charger.id);
      }}
    >
      {/* Painted EV Bay Markings on Asphalt Forecourt */}
      <mesh rotation={[-Math.PI / 2, 0, 0]} position={[-0.64, -0.832, 1.48]}>
        <planeGeometry args={[0.045, 2.35]} />
        <meshStandardMaterial color="#f8fafc" roughness={0.6} />
      </mesh>
      <mesh rotation={[-Math.PI / 2, 0, 0]} position={[0.64, -0.832, 1.48]}>
        <planeGeometry args={[0.045, 2.35]} />
        <meshStandardMaterial color="#f8fafc" roughness={0.6} />
      </mesh>
      <mesh rotation={[-Math.PI / 2, 0, 0]} position={[0, -0.832, 2.64]}>
        <planeGeometry args={[1.32, 0.06]} />
        <meshStandardMaterial color="#10b981" roughness={0.5} />
      </mesh>
      <mesh rotation={[-Math.PI / 2, 0, 0]} position={[0, -0.833, 1.48]}>
        <planeGeometry args={[1.18, 2.15]} />
        <meshStandardMaterial color={selected ? '#064e3b' : '#1e293b'} roughness={0.75} />
      </mesh>

      {/* Precast Concrete Wheel Stop */}
      <mesh position={[0, -0.77, 0.56]}>
        <boxGeometry args={[0.92, 0.1, 0.14]} />
        <meshStandardMaterial color="#cbd5e1" roughness={0.8} />
      </mesh>
      <mesh position={[0, -0.718, 0.56]}>
        <boxGeometry args={[0.7, 0.015, 0.04]} />
        <meshStandardMaterial color="#facc15" roughness={0.5} />
      </mesh>

      {/* Yellow & Black Safety Bollards Protecting Pedestal */}
      <SafetyBollard position={[-0.44, -0.82, 0.24]} />
      <SafetyBollard position={[0.44, -0.82, 0.24]} />

      {/* Concrete Pedestal Mounting Island */}
      <mesh position={[0, -0.77, -0.02]}>
        <boxGeometry args={[0.78, 0.12, 0.54]} />
        <meshStandardMaterial color="#cbd5e1" roughness={0.7} />
      </mesh>

      {/* Breathing Holographic Telemetry Ground Ring */}
      {selected && (
        <mesh ref={pulseRingRef} rotation={[-Math.PI / 2, 0, 0]} position={[0, -0.705, -0.02]}>
          <ringGeometry args={[0.38, 0.48, 32]} />
          <meshStandardMaterial color={color} emissive={color} emissiveIntensity={1.0} />
        </mesh>
      )}

      {/* Metallic Slate Chassis + Porcelain Front Bezel */}
      <mesh geometry={bodyGeometry} position={[0, 0.04, 0]}>
        <meshStandardMaterial
          color={selected ? '#0f172a' : '#1e293b'}
          metalness={0.45}
          roughness={0.28}
        />
      </mesh>
      <mesh position={[0, 0.04, 0.145]}>
        <boxGeometry args={[0.38, 1.32, 0.04]} />
        <meshStandardMaterial color="#f8fafc" metalness={0.18} roughness={0.35} />
      </mesh>

      {/* Top Crown Beacon Halo */}
      <mesh ref={frontLedRef} position={[0, 0.64, 0.17]}>
        <boxGeometry args={[0.34, 0.1, 0.03]} />
        <meshStandardMaterial color={color} emissive={color} emissiveIntensity={1.2} />
      </mesh>

      {/* Illuminated HMI Display Screen + Animated Power-Bar Telemetry Waveforms */}
      <mesh position={[0, 0.34, 0.17]}>
        <boxGeometry args={[0.26, 0.22, 0.02]} />
        <meshStandardMaterial color="#0c4a6e" emissive="#0284c7" emissiveIntensity={0.75} />
      </mesh>
      {[-0.06, 0, 0.06].map((bx, i) => (
        <mesh
          key={i}
          ref={(el) => {
            hmiBarsRef.current[i] = el;
          }}
          position={[bx, 0.33, 0.184]}
        >
          <boxGeometry args={[0.032, 0.1, 0.008]} />
          <meshStandardMaterial color={color} emissive={color} emissiveIntensity={1.55} />
        </mesh>
      ))}

      {/* Rotating Rear/Lower Cooling Fan Rotor */}
      <group ref={fanRef} position={[0, -0.34, 0.172]}>
        <mesh>
          <boxGeometry args={[0.14, 0.025, 0.01]} />
          <meshStandardMaterial color="#475569" metalness={0.6} roughness={0.3} />
        </mesh>
        <mesh rotation={[0, 0, Math.PI / 2]}>
          <boxGeometry args={[0.14, 0.025, 0.01]} />
          <meshStandardMaterial color="#475569" metalness={0.6} roughness={0.3} />
        </mesh>
      </group>

      {/* Dual Side Telemetry Status Strips */}
      <mesh ref={sideLedLeftRef} position={[-0.26, 0.12, 0]}>
        <boxGeometry args={[0.025, 0.96, 0.08]} />
        <meshStandardMaterial color={color} emissive={color} emissiveIntensity={1.0} />
      </mesh>
      <mesh ref={sideLedRightRef} position={[0.26, 0.12, 0]}>
        <boxGeometry args={[0.025, 0.96, 0.08]} />
        <meshStandardMaterial color={color} emissive={color} emissiveIntensity={1.0} />
      </mesh>

      {/* Dual-Gun Holsters + Curved Flexible Cables */}
      <mesh position={[-0.27, 0.24, 0.02]}>
        <boxGeometry args={[0.06, 0.14, 0.09]} />
        <meshStandardMaterial color="#334155" metalness={0.5} roughness={0.4} />
      </mesh>
      <mesh position={[0.27, 0.24, 0.02]}>
        <boxGeometry args={[0.06, 0.14, 0.09]} />
        <meshStandardMaterial color="#334155" metalness={0.5} roughness={0.4} />
      </mesh>
      <mesh geometry={leftCableGeometry}>
        <meshStandardMaterial color="#0f172a" roughness={0.55} />
      </mesh>
      <mesh geometry={rightCableGeometry}>
        <meshStandardMaterial color="#0f172a" roughness={0.55} />
      </mesh>
    </group>
  );
}

function BaySceneContent({
  visible,
  selectedIndex,
  activeTargetX,
  activeBayColor,
  preset,
  spacing,
  offset,
  onSelectCharger,
  customVehicleModelUrl,
  customAsphaltTextureUrl,
  customCanopyTextureUrl,
}: {
  visible: ChargerDetailItem[];
  selectedIndex: number;
  activeTargetX: number;
  activeBayColor: string;
  preset: CameraPreset;
  spacing: number;
  offset: number;
  onSelectCharger: (id: number) => void;
  customVehicleModelUrl?: string;
  customAsphaltTextureUrl?: string;
  customCanopyTextureUrl?: string;
}) {
  const proceduralAsphalt = useMemo(() => createAsphaltTexture(), []);
  const proceduralSolar = useMemo(() => createSolarPanelTexture(), []);
  const [loadedAsphalt, setLoadedAsphalt] = useState<THREE.Texture | null>(null);
  const [loadedSolar, setLoadedSolar] = useState<THREE.Texture | null>(null);

  useEffect(() => {
    if (!customAsphaltTextureUrl) {
      return;
    }
    const loader = new THREE.TextureLoader();
    loader.load(
      customAsphaltTextureUrl,
      (tex) => {
        tex.wrapS = THREE.RepeatWrapping;
        tex.wrapT = THREE.RepeatWrapping;
        setLoadedAsphalt(tex);
      },
      undefined,
      () => setLoadedAsphalt(null),
    );
  }, [customAsphaltTextureUrl]);

  useEffect(() => {
    if (!customCanopyTextureUrl) {
      return;
    }
    const loader = new THREE.TextureLoader();
    loader.load(
      customCanopyTextureUrl,
      (tex) => setLoadedSolar(tex),
      undefined,
      () => setLoadedSolar(null),
    );
  }, [customCanopyTextureUrl]);

  useEffect(() => {
    return () => {
      proceduralAsphalt?.dispose();
      proceduralSolar?.dispose();
    };
  }, [proceduralAsphalt, proceduralSolar]);

  const asphaltTexture = loadedAsphalt ?? proceduralAsphalt;
  const solarTexture = loadedSolar ?? proceduralSolar;
  const forecourtWidth = Math.max(5.8, visible.length * spacing + 3.2);
  const canopyWidth = Math.max(3.8, visible.length * spacing + 1.4);

  const solarMatRef = useRef<THREE.MeshStandardMaterial>(null);
  useFrame((state) => {
    if (solarMatRef.current) {
      solarMatRef.current.emissiveIntensity =
        0.12 + Math.sin(state.clock.getElapsedTime() * 1.4) * 0.05;
    }
  });

  return (
    <>
      <hemisphereLight args={['#ffffff', '#475569', 0.9]} />
      <ambientLight intensity={0.45} />
      <directionalLight position={[5, 8, 6]} intensity={1.15} />
      <pointLight position={[0, 1.85, 0.7]} intensity={1.2} color="#fef3c7" />

      {/* Textured Asphalt Forecourt & Perimeter Concrete Curb */}
      <mesh rotation={[-Math.PI / 2, 0, 0]} position={[0, -0.84, 1.15]}>
        <planeGeometry args={[forecourtWidth, 5.4]} />
        <meshStandardMaterial
          color={asphaltTexture ? '#ffffff' : '#334155'}
          map={asphaltTexture ?? undefined}
          roughness={0.88}
        />
      </mesh>
      <mesh position={[0, -0.8, -1.4]}>
        <boxGeometry args={[forecourtWidth, 0.09, 0.24]} />
        <meshStandardMaterial color="#e2e8f0" roughness={0.75} />
      </mesh>

      {/* Architectural Steel-and-Glass Overhead Solar Canopy */}
      <group position={[0, 0, -0.15]}>
        {[-canopyWidth / 2 + 0.35, canopyWidth / 2 - 0.35].map((cx, i) => (
          <group key={i} position={[cx, 0, -0.35]}>
            <mesh position={[0, 0.45, 0]}>
              <boxGeometry args={[0.14, 2.55, 0.14]} />
              <meshStandardMaterial color="#475569" metalness={0.72} roughness={0.28} />
            </mesh>
            <mesh position={[0, -0.76, 0]}>
              <boxGeometry args={[0.3, 0.16, 0.3]} />
              <meshStandardMaterial color="#cbd5e1" roughness={0.7} />
            </mesh>
          </group>
        ))}

        {/* Angled Solar Roof Deck + Steel Truss Frame + Glass Fascia */}
        <group position={[0, 1.72, 0.55]} rotation={[-0.08, 0, 0]}>
          <mesh>
            <boxGeometry args={[canopyWidth, 0.1, 2.65]} />
            <meshStandardMaterial color="#e2e8f0" metalness={0.45} roughness={0.32} />
          </mesh>
          <mesh rotation={[-Math.PI / 2, 0, 0]} position={[0, 0.056, 0]}>
            <planeGeometry args={[canopyWidth - 0.22, 2.4]} />
            <meshStandardMaterial
              ref={solarMatRef}
              color={solarTexture ? '#ffffff' : '#0f172a'}
              map={solarTexture ?? undefined}
              emissive="#0284c7"
              emissiveIntensity={0.12}
              metalness={0.55}
              roughness={0.2}
            />
          </mesh>
          <mesh position={[0, 0.02, 1.335]}>
            <boxGeometry args={[canopyWidth + 0.04, 0.12, 0.02]} />
            <meshStandardMaterial color="#bae6fd" transparent opacity={0.55} roughness={0.15} />
          </mesh>
          {/* Warm Under-Canopy Architectural LED Strip Lighting + Emerald Rim */}
          <mesh position={[0, -0.055, 0.1]}>
            <boxGeometry args={[canopyWidth - 0.4, 0.02, 0.26]} />
            <meshStandardMaterial color="#fef3c7" emissive="#fde68a" emissiveIntensity={1.15} />
          </mesh>
          <mesh position={[0, -0.055, 1.24]}>
            <boxGeometry args={[canopyWidth - 0.2, 0.02, 0.06]} />
            <meshStandardMaterial color="#10b981" emissive="#10b981" emissiveIntensity={0.9} />
          </mesh>
          {/* Soft Atmospheric Canopy Downlight Cone */}
          <mesh position={[0, -1.05, 0.1]}>
            <coneGeometry args={[canopyWidth * 0.42, 2.1, 24, 1, true]} />
            <meshBasicMaterial color="#fef9c3" transparent opacity={0.05} side={THREE.DoubleSide} />
          </mesh>
        </group>
      </group>

      <OrbitCameraRig targetX={activeTargetX} preset={preset} bayCount={visible.length} />

      {visible.map((ch, idx) => (
        <ChargerPedestal
          key={ch.id}
          charger={ch}
          positionX={idx * spacing - offset}
          selected={selectedIndex === idx}
          onSelect={onSelectCharger}
        />
      ))}

      {visible.length > 0 && (
        <>
          <AnimatedEvCar
            targetX={selectedIndex * spacing - offset}
            accentColor={activeBayColor}
            customModelUrl={customVehicleModelUrl}
          />
          <EnergyFlowUmbilical
            positionX={selectedIndex * spacing - offset}
            accentColor={activeBayColor}
          />
        </>
      )}
    </>
  );
}

function StationBayFallback({
  chargers,
  selectedChargerId,
  onSelectCharger,
}: {
  chargers: ChargerDetailItem[];
  selectedChargerId: number | null;
  onSelectCharger: (id: number) => void;
}) {
  return (
    <div
      data-testid="station-bay-fallback"
      className="vg-studio-bg flex flex-wrap items-end justify-center gap-4 rounded-2xl border border-slate-200 p-6"
    >
      {chargers.map((ch) => {
        const active = selectedChargerId === ch.id;
        const hex = statusColor(ch.liveAvailabilityStatus);
        return (
          <button
            key={ch.id}
            type="button"
            onClick={() => onSelectCharger(ch.id)}
            className={`vg-press flex w-40 flex-col items-center rounded-2xl border bg-white p-3.5 text-center shadow-xs ${
              active
                ? 'border-sky-500 ring-2 ring-sky-200'
                : 'border-slate-200 hover:-translate-y-0.5 hover:border-slate-300'
            }`}
          >
            <div className="h-2.5 w-16 rounded-full" style={{ backgroundColor: hex }} />
            <span className="mt-2 text-xs font-bold text-slate-900">{ch.externalRef}</span>
            <span className="font-mono-num text-[11px] font-semibold" style={{ color: hex }}>
              {ch.liveAvailabilityStatus}
            </span>
            <span className="mt-0.5 text-[11px] text-slate-500">
              {ch.connectorType} • {ch.powerKw} kW
            </span>
          </button>
        );
      })}
    </div>
  );
}

export function StationBay3D({
  chargers,
  selectedChargerId,
  onSelectCharger,
  customVehicleModelUrl,
  customAsphaltTextureUrl,
  customCanopyTextureUrl,
}: {
  chargers: ChargerDetailItem[];
  selectedChargerId: number | null;
  onSelectCharger: (id: number) => void;
  customVehicleModelUrl?: string;
  customAsphaltTextureUrl?: string;
  customCanopyTextureUrl?: string;
}) {
  const visible = chargers.slice(0, 6);
  const spacing = 1.65;
  const offset = ((visible.length - 1) * spacing) / 2;
  const [preset, setPreset] = useState<CameraPreset>('overview');

  const selectedIndex = useMemo(() => {
    const idx = visible.findIndex((c) => c.id === selectedChargerId);
    return idx >= 0 ? idx : 0;
  }, [visible, selectedChargerId]);

  const activeTargetX = useMemo(() => {
    if (preset.startsWith('bay-')) {
      const bayIndex = Number(preset.replace('bay-', ''));
      if (Number.isFinite(bayIndex) && visible[bayIndex]) {
        return bayIndex * spacing - offset;
      }
    }
    return visible[selectedIndex] ? selectedIndex * spacing - offset : 0;
  }, [preset, visible, selectedIndex, spacing, offset]);

  const activeBayColor = statusColor(visible[selectedIndex]?.liveAvailabilityStatus ?? 'AVAILABLE');

  const handlePresetClick = (next: CameraPreset) => {
    setPreset(next);
    if (next.startsWith('bay-')) {
      const idx = Number(next.replace('bay-', ''));
      if (visible[idx]) {
        onSelectCharger(visible[idx].id);
      }
    }
  };

  return (
    <div className="space-y-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="inline-flex items-center gap-1.5 text-xs font-bold text-slate-600">
          <Camera className="h-3.5 w-3.5 text-emerald-600" />
          3D Digital-Twin Canopy View
          <span className="hidden font-normal text-slate-400 sm:inline">
            • Drag to orbit, scroll to zoom
          </span>
        </span>
        <div className="inline-flex flex-wrap rounded-xl border border-slate-200 bg-white p-0.5 shadow-2xs">
          <button
            type="button"
            onClick={() => handlePresetClick('overview')}
            className={`vg-press rounded-lg px-2.5 py-1 text-xs font-bold ${
              preset === 'overview'
                ? 'bg-emerald-600 text-white'
                : 'text-slate-600 hover:bg-slate-50'
            }`}
          >
            Overview
          </button>
          {visible.map((ch, idx) => {
            const key: CameraPreset = `bay-${idx}`;
            return (
              <button
                key={ch.id}
                type="button"
                onClick={() => handlePresetClick(key)}
                className={`vg-press rounded-lg px-2.5 py-1 text-xs font-bold ${
                  preset === key ? 'bg-sky-600 text-white' : 'text-slate-600 hover:bg-slate-50'
                }`}
              >
                Bay {idx + 1}
              </button>
            );
          })}
        </div>
      </div>

      <WebGLGuard
        fallback={
          <StationBayFallback
            chargers={visible}
            selectedChargerId={selectedChargerId}
            onSelectCharger={onSelectCharger}
          />
        }
      >
        <div className="vg-studio-bg h-80 w-full overflow-hidden rounded-2xl border border-slate-200 lg:h-96">
          <Canvas
            camera={{
              position: [0.8, 2.35, Math.max(5.6, visible.length * 1.45 + 2.4)],
              fov: 42,
            }}
          >
            <BaySceneContent
              visible={visible}
              selectedIndex={selectedIndex}
              activeTargetX={activeTargetX}
              activeBayColor={activeBayColor}
              preset={preset}
              spacing={spacing}
              offset={offset}
              onSelectCharger={onSelectCharger}
              customVehicleModelUrl={customVehicleModelUrl}
              customAsphaltTextureUrl={customAsphaltTextureUrl}
              customCanopyTextureUrl={customCanopyTextureUrl}
            />
          </Canvas>
        </div>
      </WebGLGuard>
    </div>
  );
}
