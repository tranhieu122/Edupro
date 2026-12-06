/**
 * EduRepo 3.0 Interactive 3D GLB Book Showcase (Three.js + OrbitControls + GLTFLoader)
 * - Loads real downloaded /models/books-stack.glb (Poly Pizza)
 * - Click & drag to rotate 360° horizontally and vertically with smooth inertia damping
 * - Studio PBR lighting via RoomEnvironment + directional key/rim lights
 * - Instant fallback image if WebGL is unavailable or prefers-reduced-motion is enabled
 * - Auto-pauses off-viewport / hidden tab & disposes WebGL resources on pagehide
 */

export async function initHero3D() {
    const stage = document.querySelector("[data-hero-3d-stage]");
    if (!stage || stage.dataset.hero3dInit === "true") return;
    stage.dataset.hero3dInit = "true";

    const reducedMotion = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    const canvas = stage.querySelector("[data-hero-3d-canvas]");
    const modelUrl = stage.dataset.modelUrl || "/images/models/books-stack.glb";
    if (!canvas) return;

    let THREE, OrbitControls, GLTFLoader, RoomEnvironment;
    try {
        [THREE, { OrbitControls }, { GLTFLoader }, { RoomEnvironment }] = await Promise.all([
            import("../vendor/three.module.min.js"),
            import("../vendor/OrbitControls.js"),
            import("../vendor/GLTFLoader.js"),
            import("../vendor/RoomEnvironment.js")
        ]);
    } catch {
        return; // Keep static fallback
    }

    let renderer;
    try {
        renderer = new THREE.WebGLRenderer({
            canvas,
            alpha: true,
            antialias: true,
            powerPreference: "high-performance"
        });
    } catch {
        return; // Keep static fallback if WebGL is unavailable
    }

    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = 1.15;

    const scene = new THREE.Scene();
    const pmrem = new THREE.PMREMGenerator(renderer);
    const envTex = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
    scene.environment = envTex;

    const camera = new THREE.PerspectiveCamera(36, 1, 0.1, 100);
    camera.position.set(2.4, 1.55, 3.4);

    // Studio Multi-Tone Lighting (Warm Key + Cyan Fill + Indigo Rim + Amber Bounce)
    const hemi = new THREE.HemisphereLight(0xffffff, 0xbae6fd, 1.05);
    const key = new THREE.DirectionalLight(0xfffbeb, 1.55);
    key.position.set(4.5, 6.5, 5);
    const rim = new THREE.DirectionalLight(0x6366f1, 1.25);
    rim.position.set(-4.5, 2.5, -3.5);
    const cyanFill = new THREE.PointLight(0x06b6d4, 2.4, 14);
    cyanFill.position.set(3.2, -1.2, 2.6);
    const coralAccent = new THREE.PointLight(0xf472b6, 1.5, 12);
    coralAccent.position.set(-3.2, 1.8, 2.4);
    scene.add(hemi, key, rim, cyanFill, coralAccent);

    // 3D Glowing Orbital Rings around the book stack
    const orbitGroup = new THREE.Group();
    const ringGeo1 = new THREE.TorusGeometry(1.78, 0.018, 16, 96);
    const ringMat1 = new THREE.MeshStandardMaterial({
        color: 0x3b82f6,
        emissive: 0x2563eb,
        emissiveIntensity: 0.55,
        metalness: 0.4,
        roughness: 0.25,
        transparent: true,
        opacity: 0.65
    });
    const ring1 = new THREE.Mesh(ringGeo1, ringMat1);
    ring1.rotation.set(Math.PI / 2.35, 0.28, 0.15);

    const ringGeo2 = new THREE.TorusGeometry(2.05, 0.012, 16, 96);
    const ringMat2 = new THREE.MeshStandardMaterial({
        color: 0x06b6d4,
        emissive: 0x0891b2,
        emissiveIntensity: 0.5,
        metalness: 0.35,
        roughness: 0.3,
        transparent: true,
        opacity: 0.45
    });
    const ring2 = new THREE.Mesh(ringGeo2, ringMat2);
    ring2.rotation.set(Math.PI / 1.85, -0.45, -0.2);
    orbitGroup.add(ring1, ring2);
    scene.add(orbitGroup);

    // 3D Floating Colorful Knowledge Particles
    const particleCount = 52;
    const pPositions = new Float32Array(particleCount * 3);
    const pColors = new Float32Array(particleCount * 3);
    const palette = [
        new THREE.Color(0x2563eb),
        new THREE.Color(0x06b6d4),
        new THREE.Color(0x7c3aed),
        new THREE.Color(0xf59e0b),
        new THREE.Color(0xec4899)
    ];
    for (let i = 0; i < particleCount; i++) {
        const radius = 1.65 + (i % 7) * 0.19;
        const theta = (i / particleCount) * Math.PI * 2 * 2.3;
        const y = ((i % 11) - 5) * 0.28;
        pPositions[i * 3] = Math.cos(theta) * radius;
        pPositions[i * 3 + 1] = y;
        pPositions[i * 3 + 2] = Math.sin(theta) * radius;
        const c = palette[i % palette.length];
        pColors[i * 3] = c.r;
        pColors[i * 3 + 1] = c.g;
        pColors[i * 3 + 2] = c.b;
    }
    const particleGeo = new THREE.BufferGeometry();
    particleGeo.setAttribute("position", new THREE.BufferAttribute(pPositions, 3));
    particleGeo.setAttribute("color", new THREE.BufferAttribute(pColors, 3));
    const particleMat = new THREE.PointsMaterial({
        size: 0.085,
        vertexColors: true,
        transparent: true,
        opacity: 0.85,
        sizeAttenuation: true
    });
    const particles = new THREE.Points(particleGeo, particleMat);
    scene.add(particles);

    // Interactive OrbitControls — click & drag horizontally and vertically!
    const controls = new OrbitControls(camera, canvas);
    controls.enableDamping = true;
    controls.dampingFactor = 0.07;
    controls.enableZoom = false; // Keep page vertical scrolling smooth
    controls.enablePan = false;
    controls.enableRotate = true;
    controls.rotateSpeed = 0.9;
    controls.minPolarAngle = 0.12;
    controls.maxPolarAngle = Math.PI - 0.12;
    controls.autoRotate = !reducedMotion;
    controls.autoRotateSpeed = 1.35;

    controls.addEventListener("start", () => {
        stage.classList.add("is-dragging");
        controls.autoRotate = false;
    });
    controls.addEventListener("end", () => {
        stage.classList.remove("is-dragging");
    });

    const resize = () => {
        const rect = stage.getBoundingClientRect();
        const w = Math.max(1, Math.floor(rect.width));
        const h = Math.max(1, Math.floor(rect.height));
        renderer.setSize(w, h, false);
        camera.aspect = w / h;
        camera.updateProjectionMatrix();
    };
    resize();
    const resizeObserver = new ResizeObserver(resize);
    resizeObserver.observe(stage);

    // Load real GLB model
    const loader = new GLTFLoader();
    let loadedRoot = null;
    try {
        const gltf = await loader.loadAsync(modelUrl);
        loadedRoot = gltf.scene;

        // Auto-center and normalize scale to fit stage cleanly
        const box = new THREE.Box3().setFromObject(loadedRoot);
        const size = new THREE.Vector3();
        const center = new THREE.Vector3();
        box.getSize(size);
        box.getCenter(center);

        const maxDim = Math.max(size.x, size.y, size.z) || 1;
        const scale = 2.22 / maxDim;
        loadedRoot.scale.setScalar(scale);
        loadedRoot.position.set(-center.x * scale, -center.y * scale, -center.z * scale);

        scene.add(loadedRoot);
        stage.classList.add("is-webgl-ready");
    } catch {
        renderer.dispose();
        pmrem.dispose();
        envTex.dispose();
        return; // Keep fallback image
    }

    let isVisible = true;
    let rafId = 0;
    const baseY = loadedRoot ? loadedRoot.position.y : 0;
    const startedAt = performance.now();

    const animate = () => {
        if (!isVisible || document.hidden) {
            rafId = 0;
            return;
        }
        const elapsed = (performance.now() - startedAt) * 0.001;
        if (!reducedMotion) {
            if (loadedRoot) {
                loadedRoot.position.y = baseY + Math.sin(elapsed * 1.4) * 0.065;
            }
            ring1.rotation.z = elapsed * 0.28;
            ring2.rotation.z = -elapsed * 0.2;
            particles.rotation.y = elapsed * 0.14;
            particles.rotation.x = Math.sin(elapsed * 0.4) * 0.08;
        }
        controls.update();
        renderer.render(scene, camera);
        rafId = requestAnimationFrame(animate);
    };

    const startLoop = () => {
        if (!rafId && isVisible && !document.hidden) {
            rafId = requestAnimationFrame(animate);
        }
    };

    const io = new IntersectionObserver((entries) => {
        isVisible = entries.some((entry) => entry.isIntersecting);
        if (isVisible) startLoop();
    }, { threshold: 0.05 });
    io.observe(stage);

    const onVisibility = () => {
        if (!document.hidden && isVisible) startLoop();
    };
    document.addEventListener("visibilitychange", onVisibility);

    startLoop();

    // Full WebGL disposal on pagehide
    window.addEventListener("pagehide", () => {
        if (rafId) cancelAnimationFrame(rafId);
        io.disconnect();
        resizeObserver.disconnect();
        document.removeEventListener("visibilitychange", onVisibility);
        controls.dispose();
        if (loadedRoot) {
            loadedRoot.traverse((obj) => {
                if (obj.geometry) obj.geometry.dispose();
                if (obj.material) {
                    const mats = Array.isArray(obj.material) ? obj.material : [obj.material];
                    mats.forEach((m) => m.dispose());
                }
            });
        }
        ringGeo1.dispose();
        ringMat1.dispose();
        ringGeo2.dispose();
        ringMat2.dispose();
        particleGeo.dispose();
        particleMat.dispose();
        envTex.dispose();
        pmrem.dispose();
        renderer.dispose();
    }, { once: true });
}
