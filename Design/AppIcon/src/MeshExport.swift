import Foundation
import Metal
import SceneKit
import simd

/// Maille le champ de distance (surface nets), coupe les triangles sur les limites de matiere et ecrit un USDZ.
func exportMesh(lib: MTLLibrary, dev: MTLDevice, queue: MTLCommandQueue, side: MTLTexture, face: MTLTexture, uniforms: Uniforms, step h: Float, to path: String) {
    struct GridInfo { var origin: SIMD4<Float>; var dim: SIMD4<UInt32> }
    func pipe(_ n: String) -> MTLComputePipelineState { try! dev.makeComputePipelineState(function: lib.makeFunction(name: n)!) }
    func run(_ p: MTLComputePipelineState, _ size: MTLSize, _ tg: MTLSize, _ set: (MTLComputeCommandEncoder) -> Void) {
        let cb = queue.makeCommandBuffer()!, e = cb.makeComputeCommandEncoder()!
        e.setComputePipelineState(p); e.setTexture(side, index: 0); e.setTexture(face, index: 1); set(e)
        e.dispatchThreads(size, threadsPerThreadgroup: tg); e.endEncoding(); cb.commit(); cb.waitUntilCompleted()
        if let err = cb.error { print("mesh:", err); exit(1) }
    }
    var u = uniforms
    let origin = SIMD3<Float>(-2.13, -1.15, -0.03), ext = SIMD3<Float>(4.42, 2.30, 1.92)
    let nx = Int(ext.x / h), ny = Int(ext.y / h), nz = Int(ext.z / h)
    var g = GridInfo(origin: SIMD4(origin, h), dim: [UInt32(nx), UInt32(ny), UInt32(nz), 0])
    let field = dev.makeBuffer(length: nx * ny * nz * 4, options: .storageModeShared)!
    run(pipe("sampleGrid"), MTLSize(width: nx, height: ny, depth: nz), MTLSize(width: 8, height: 8, depth: 4)) {
        $0.setBytes(&g, length: MemoryLayout<GridInfo>.stride, index: 0); $0.setBuffer(field, offset: 0, index: 1)
    }
    let f = field.contents().bindMemory(to: Float.self, capacity: nx * ny * nz)
    func at(_ x: Int, _ y: Int, _ z: Int) -> Int { (z * ny + y) * nx + x }

    // surface nets
    var cell = [Int32](repeating: -1, count: nx * ny * nz), pts: [SIMD4<Float>] = []
    let corner: [(Int, Int, Int)] = (0..<8).map { ($0 & 1, ($0 >> 1) & 1, ($0 >> 2) & 1) }
    let edges: [(Int, Int)] = [(0,1),(2,3),(4,5),(6,7),(0,2),(1,3),(4,6),(5,7),(0,4),(1,5),(2,6),(3,7)]
    for z in 0..<nz - 1 { for y in 0..<ny - 1 { for x in 0..<nx - 1 {
        var v = [Float](repeating: 0, count: 8), neg = 0
        if abs(f[at(x, y, z)]) > 4 * h { continue }
        for i in 0..<8 { v[i] = f[at(x + corner[i].0, y + corner[i].1, z + corner[i].2)]; if v[i] < 0 { neg += 1 } }
        if neg == 0 || neg == 8 { continue }
        var s = SIMD3<Float>(), n: Float = 0
        for (a, b) in edges where (v[a] < 0) != (v[b] < 0) {
            let t = v[a] / (v[a] - v[b])
            let pa = SIMD3(Float(corner[a].0), Float(corner[a].1), Float(corner[a].2)), pb = SIMD3(Float(corner[b].0), Float(corner[b].1), Float(corner[b].2))
            s += pa + (pb - pa) * t; n += 1
        }
        cell[at(x, y, z)] = Int32(pts.count)
        pts.append(SIMD4(origin + h * (SIMD3(Float(x), Float(y), Float(z)) + s / n), 0))
    } } }
    var tris: [SIMD3<Int32>] = []
    func quad(_ a: Int32, _ b: Int32, _ c: Int32, _ d: Int32, _ flip: Bool) {
        guard a >= 0, b >= 0, c >= 0, d >= 0 else { return }
        func P3(_ i: Int32) -> SIMD3<Float> { let q = pts[Int(i)]; return [q.x, q.y, q.z] }
        let q = flip ? [a, d, c, b] : [a, b, c, d]
        if simd_distance(P3(q[0]), P3(q[2])) <= simd_distance(P3(q[1]), P3(q[3])) { tris += [[q[0], q[1], q[2]], [q[0], q[2], q[3]]] }
        else { tris += [[q[0], q[1], q[3]], [q[1], q[2], q[3]]] }
    }
    for z in 1..<nz - 1 { for y in 1..<ny - 1 { for x in 1..<nx - 1 {
        let s = f[at(x, y, z)] < 0
        if s != (f[at(x + 1, y, z)] < 0) { quad(cell[at(x, y - 1, z - 1)], cell[at(x, y, z - 1)], cell[at(x, y, z)], cell[at(x, y - 1, z)], !s) }
        if s != (f[at(x, y + 1, z)] < 0) { quad(cell[at(x - 1, y, z - 1)], cell[at(x, y, z - 1)], cell[at(x, y, z)], cell[at(x - 1, y, z)], s) }
        if s != (f[at(x, y, z + 1)] < 0) { quad(cell[at(x - 1, y - 1, z)], cell[at(x, y - 1, z)], cell[at(x, y, z)], cell[at(x - 1, y, z)], !s) }
    } } }

    // projection sur la surface exacte
    func project(_ p: [SIMD4<Float>]) -> ([SIMD4<Float>], [SIMD4<Float>]) {
        let a = dev.makeBuffer(bytes: p, length: p.count * 16)!, n = dev.makeBuffer(length: p.count * 16)!
        run(pipe("projectPoints"), MTLSize(width: p.count, height: 1, depth: 1), MTLSize(width: 64, height: 1, depth: 1)) {
            $0.setBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 0); $0.setBuffer(a, offset: 0, index: 1); $0.setBuffer(n, offset: 0, index: 2)
        }
        func arr(_ b: MTLBuffer) -> [SIMD4<Float>] { Array(UnsafeBufferPointer(start: b.contents().bindMemory(to: SIMD4<Float>.self, capacity: p.count), count: p.count)) }
        return (arr(a), arr(n))
    }
    var pos = project(pts).0

    // decoupe des triangles sur les limites de matiere : des bords nets meme avec un maillage leger
    struct Edge: Hashable { var a: Int32, b: Int32; init(_ i: Int32, _ j: Int32) { a = min(i, j); b = max(i, j) } }
    func material(_ i: Int32) -> Int { Int(pos[Int(i)].w + 0.5) }
    var cuts = [Edge: Int32](), ea: [SIMD4<Float>] = [], eb: [SIMD4<Float>] = []
    for t in tris { for (i, j) in [(t.x, t.y), (t.y, t.z), (t.z, t.x)] where material(i) != material(j) {
        let e = Edge(i, j)
        if cuts[e] == nil { cuts[e] = Int32(pos.count + ea.count); ea.append(pos[Int(e.a)]); eb.append(pos[Int(e.b)]) }
    } }
    if !ea.isEmpty {
        let ba = dev.makeBuffer(bytes: ea, length: ea.count * 16)!, bb = dev.makeBuffer(bytes: eb, length: eb.count * 16)!
        run(pipe("crossEdges"), MTLSize(width: ea.count, height: 1, depth: 1), MTLSize(width: 64, height: 1, depth: 1)) {
            $0.setBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 0); $0.setBuffer(ba, offset: 0, index: 1); $0.setBuffer(bb, offset: 0, index: 2)
        }
        pos += UnsafeBufferPointer(start: ba.contents().bindMemory(to: SIMD4<Float>.self, capacity: ea.count), count: ea.count)
    }
    var cls: [Int] = [], pieces: [SIMD3<Int32>] = []
    for t in tris {
        let v = [t.x, t.y, t.z], m = v.map(material)
        func add(_ a: Int32, _ b: Int32, _ c: Int32, _ k: Int) { pieces.append([a, b, c]); cls.append(k) }
        if m[0] == m[1], m[1] == m[2] { add(v[0], v[1], v[2], m[0]); continue }
        if let k = (0..<3).first(where: { m[($0 + 1) % 3] == m[($0 + 2) % 3] }) {   // un sommet seul face aux deux autres
            let a = v[k], b = v[(k + 1) % 3], c = v[(k + 2) % 3], ab = cuts[Edge(a, b)]!, ac = cuts[Edge(a, c)]!
            add(a, ab, ac, m[k]); add(ab, b, c, m[(k + 1) % 3]); add(ab, c, ac, m[(k + 1) % 3])
        } else {                                                                      // trois matieres : elles se rejoignent au centre
            let center = Int32(pos.count)
            pos.append((pos[Int(v[0])] + pos[Int(v[1])] + pos[Int(v[2])]) / 3)
            for k in 0..<3 {
                let next = cuts[Edge(v[k], v[(k + 1) % 3])]!, last = cuts[Edge(v[k], v[(k + 2) % 3])]!
                add(v[k], next, center, m[k]); add(v[k], center, last, m[k])
            }
        }
    }
    tris = pieces
    // normales lissees, ponderees par l'aire des faces : pas de scintillement dans les rainures
    var nrm = [SIMD4<Float>](repeating: .zero, count: pos.count)
    for t in tris {
        func P3(_ i: Int32) -> SIMD3<Float> { let q = pos[Int(i)]; return [q.x, q.y, q.z] }
        let n = SIMD4(simd_cross(P3(t.y) - P3(t.x), P3(t.z) - P3(t.x)), 0)
        nrm[Int(t.x)] += n; nrm[Int(t.y)] += n; nrm[Int(t.z)] += n
    }
    for i in nrm.indices { let l = simd_length(nrm[i]); if l > 0 { nrm[i] /= l } }

    // SceneKit : y vers le haut, x du vehicule -> z (avant), y -> x
    func swizzle(_ v: SIMD4<Float>) -> SCNVector3 { SCNVector3(v.y, v.z, v.x) }
    let mats: [(String, SIMD3<Float>, Float, Float)] = [   // nom, couleur lineaire, metal, rugosite
        ("Peinture", [0.80, 0.81, 0.82], 0, 0.18), ("Vitre", [0.014, 0.022, 0.034], 0, 0.04), ("Anthracite", [0.050, 0.053, 0.060], 0, 0.42),
        ("NoirLaque", [0.014, 0.015, 0.018], 0, 0.12), ("Caoutchouc", [0.020, 0.021, 0.024], 0, 0.75), ("FeuRouge", [0.56, 0.006, 0.011], 0, 0.10),
        ("Clignotant", [0.95, 0.34, 0.03], 0, 0.10), ("Optique", [0.62, 0.65, 0.70], 0.2, 0.15), ("Enjoliveur", [0.52, 0.54, 0.57], 0, 0.30), ("Eclair", [0.90, 0.91, 0.92], 0, 0.25),
    ]
    let scene = SCNScene(), root = SCNNode(); root.name = "KangooZE"; scene.rootNode.addChildNode(root)
    for (k, m) in mats.enumerated() {
        var remap = [Int32: Int32](), vs: [SCNVector3] = [], ns: [SCNVector3] = [], idx: [Int32] = []
        for (i, t) in tris.enumerated() where cls[i] == k {
            for v in [t.x, t.y, t.z] {
                if let r = remap[v] { idx.append(r) } else { let r = Int32(vs.count); remap[v] = r; vs.append(swizzle(pos[Int(v)])); ns.append(swizzle(nrm[Int(v)])); idx.append(r) }
            }
        }
        if idx.isEmpty { continue }
        let geo = SCNGeometry(sources: [SCNGeometrySource(vertices: vs), SCNGeometrySource(normals: ns)], elements: [SCNGeometryElement(indices: idx, primitiveType: .triangles)])
        let mat = SCNMaterial(); mat.name = m.0; mat.lightingModel = .physicallyBased
        // SceneKit ecrit les composantes sRGB telles quelles, et USD les lit comme lineaires : on donne donc les valeurs lineaires
        mat.diffuse.contents = CGColor(srgbRed: CGFloat(m.1.x), green: CGFloat(m.1.y), blue: CGFloat(m.1.z), alpha: 1)
        mat.metalness.contents = NSNumber(value: m.2); mat.roughness.contents = NSNumber(value: m.3)
        geo.materials = [mat]; geo.name = m.0
        let node = SCNNode(geometry: geo); node.name = m.0; root.addChildNode(node)
    }
    let ok = scene.write(to: URL(fileURLWithPath: path), options: nil, delegate: nil, progressHandler: nil)
    print("maillage : \(pos.count) sommets, \(tris.count) triangles, ecriture \(ok ? "ok" : "ECHEC")")
}
