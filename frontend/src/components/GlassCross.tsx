import { useEffect, useMemo, useRef } from "react";
import { Canvas, useFrame, useThree } from "@react-three/fiber";
import { Color, DoubleSide, ExtrudeGeometry, MathUtils, PMREMGenerator, Shape, type Group } from "three";
import { RoomEnvironment } from "three/examples/jsm/environments/RoomEnvironment.js";
import { toCreasedNormals } from "three/examples/jsm/utils/BufferGeometryUtils.js";

/** The medical cross, extruded, with soft corners and edges. */
function crossGeometry() {
  const a = 0.46, b = 1.36, r = 0.13;
  const points = [[a, b], [a, a], [b, a], [b, -a], [a, -a], [a, -b], [-a, -b], [-a, -a], [-b, -a], [-b, a], [-a, a], [-a, b]];
  const shape = new Shape();
  points.forEach(([x, y], i) => {
    const toward = ([px, py]: number[]) => [x + Math.sign(px - x) * r, y + Math.sign(py - y) * r] as const;
    const [inX, inY] = toward(points[(i + 11) % 12]);
    const [outX, outY] = toward(points[(i + 1) % 12]);
    if (i === 0) shape.moveTo(inX, inY); else shape.lineTo(inX, inY);
    shape.quadraticCurveTo(x, y, outX, outY);
  });
  shape.closePath();
  const body = new ExtrudeGeometry(shape, { depth: 0.46, bevelEnabled: true, bevelThickness: 0.14, bevelSize: 0.12, bevelSegments: 10, curveSegments: 12 }).center();
  return toCreasedNormals(body, 0.6);
}

/** Soft studio light for the reflections, generated here: nothing is downloaded. */
function StudioLight() {
  const { gl, scene } = useThree();
  useEffect(() => {
    const pmrem = new PMREMGenerator(gl);
    const env = pmrem.fromScene(new RoomEnvironment(), 0.04);
    scene.environment = env.texture;
    return () => { scene.environment = null; env.dispose(); pmrem.dispose(); };
  }, [gl, scene]);
  return null;
}

/** The panel's own colour behind the glass: what shows through it is the page, in both themes. */
function Backdrop() {
  const { gl, scene, invalidate } = useThree();
  useEffect(() => {
    const paint = () => { scene.background = new Color(getComputedStyle(gl.domElement).getPropertyValue("--wash").trim()); invalidate(); };
    paint();
    const theme = new MutationObserver(paint);
    theme.observe(document.documentElement, { attributeFilter: ["data-theme"] });
    return () => theme.disconnect();
  }, [gl, scene, invalidate]);
  return null;
}

function Cross({ paused }: { paused: boolean }) {
  const group = useRef<Group>(null);
  const turn = useRef(0);
  const pointer = useRef({ x: 0, y: 0 });
  const geometry = useMemo(crossGeometry, []);
  useEffect(() => () => geometry.dispose(), [geometry]);
  // The whole window moves the cross, not only the pointer over it.
  useEffect(() => {
    const onMove = (e: PointerEvent) => { pointer.current = { x: (e.clientX / window.innerWidth) * 2 - 1, y: (e.clientY / window.innerHeight) * 2 - 1 }; };
    window.addEventListener("pointermove", onMove, { passive: true });
    return () => window.removeEventListener("pointermove", onMove);
  }, []);
  useFrame((_, delta) => {
    const g = group.current;
    if (!g || paused) return;
    const dt = Math.min(delta, 0.05);
    turn.current += dt * 0.22;
    // Sways either side of its best angle instead of showing its thin edge.
    g.rotation.y = MathUtils.damp(g.rotation.y, -0.5 + Math.sin(turn.current) * 0.5 + pointer.current.x * 0.22, 1.6, dt);
    g.rotation.x = MathUtils.damp(g.rotation.x, 0.2 + pointer.current.y * 0.14, 1.6, dt);
    g.position.y = Math.sin(turn.current * 1.7) * 0.05;
  });
  return (
    <group ref={group} rotation={[0.2, -0.5, 0]}>
      <mesh geometry={geometry}>
        <meshPhysicalMaterial color="#effdf8" side={DoubleSide} transmission={1} thickness={0.8} roughness={0.34} ior={1.28} attenuationColor="#3fb3a5" attenuationDistance={1.5}
          emissive="#1f9c8e" emissiveIntensity={0.14} clearcoat={0.7} clearcoatRoughness={0.2} envMapIntensity={0.75} />
      </mesh>
    </group>
  );
}

/** Loaded on demand (three.js): see HeroCross. */
export default function GlassCross({ paused, active }: { paused: boolean; active: boolean }) {
  return (
    <Canvas className="cross-live" aria-hidden="true" dpr={[1, 2]} camera={{ position: [0, 0, 6.4], fov: 32 }}
      frameloop={active && !paused ? "always" : "demand"}>
      <Backdrop />
      <StudioLight />
      <directionalLight position={[-3, 4, 5]} intensity={0.6} />
      <Cross paused={paused} />
    </Canvas>
  );
}
