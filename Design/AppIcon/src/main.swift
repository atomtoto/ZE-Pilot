import Foundation
import Metal
import simd
import ImageIO
import UniformTypeIdentifiers

// Rendu du Kangoo Z.E. en calques PNG transparents pour Icon Composer.
// usage : render <dossier shader> <dossier sortie> <taille> <spp> <vue|theme|all> [...]   -> <sortie>/<theme>/<vue>-*.png

struct Uniforms {
    var camPos = SIMD4<Float>(), camRight = SIMD4<Float>(), camUp = SIMD4<Float>(), camFwd = SIMD4<Float>()
    var keyDir = SIMD4<Float>(), ground = SIMD4<Float>(), paint = SIMD4<Float>(), accent = SIMD4<Float>(1, 1, 1, 0)
    var shift = SIMD2<Float>()
    var width: UInt32 = 0, height: UInt32 = 0, frame: UInt32 = 0, spp: UInt32 = 0
    var lightsOn: Float = 0, envAz: Float = 0, night: Float = 0, key: Float = 1
}

//         render <dossier shader> --usdz <fichier> [pas en mm]

let args = CommandLine.arguments
let meshMode = args.count >= 4 && args[2] == "--usdz"
guard meshMode || args.count >= 6 else { print("usage: render <shaders> <sortie> <taille> <spp> <vue|all>..."); exit(1) }
let shaderDir = args[1], outDir = args[2], size = meshMode ? 0 : Int(args[3])!, spp = meshMode ? 0 : Int(args[4])!
let wanted = meshMode ? ["all"] : Array(args[5...])
let pickedThemes = Theme.all.filter { wanted.contains($0.name) }, themes = pickedThemes.isEmpty ? Theme.all : pickedThemes
let views = wanted.contains("all") ? View.all : View.all.filter { wanted.contains($0.name) }
guard !views.isEmpty else { print("vues : " + View.all.map(\.name).joined(separator: " ")); exit(1) }

let dev = MTLCreateSystemDefaultDevice()!, queue = dev.makeCommandQueue()!
let lib: MTLLibrary
do { lib = try dev.makeLibrary(source: ["kangoo", "mesh"].map { try String(contentsOfFile: "\(shaderDir)/\($0).metal", encoding: .utf8) }.joined(separator: "\n"), options: nil) }
catch { print(error); exit(1) }
let bake = try! dev.makeComputePipelineState(function: lib.makeFunction(name: "bakeSDF")!)
let render = try! dev.makeComputePipelineState(function: lib.makeFunction(name: "render")!)

func bakeMaps(_ shapes: [[[P]]], domain: SIMD4<Float>, step: Float) -> MTLTexture {
    let d = MTLTextureDescriptor()
    d.textureType = .type2DArray; d.pixelFormat = .r16Float; d.arrayLength = shapes.count
    d.width = Int(domain.z / step); d.height = Int(domain.w / step); d.usage = [.shaderRead, .shaderWrite]; d.storageMode = .private
    let tex = dev.makeTexture(descriptor: d)!
    var pts: [P] = [], contours: [SIMD2<UInt32>] = [], slices: [SIMD2<UInt32>] = [], dom = domain
    for s in shapes {
        slices.append([UInt32(contours.count), UInt32(s.count)])
        for c in s { contours.append([UInt32(pts.count), UInt32(c.count)]); pts += c }
    }
    let cb = queue.makeCommandBuffer()!, e = cb.makeComputeCommandEncoder()!
    e.setComputePipelineState(bake); e.setTexture(tex, index: 0)
    e.setBuffer(dev.makeBuffer(bytes: pts, length: pts.count * 8), offset: 0, index: 0)
    e.setBuffer(dev.makeBuffer(bytes: contours, length: contours.count * 8), offset: 0, index: 1)
    e.setBuffer(dev.makeBuffer(bytes: slices, length: slices.count * 8), offset: 0, index: 2)
    e.setBytes(&dom, length: 16, index: 3)
    e.dispatchThreads(MTLSize(width: d.width, height: d.height, depth: shapes.count), threadsPerThreadgroup: MTLSize(width: 16, height: 16, depth: 1))
    e.endEncoding(); cb.commit(); cb.waitUntilCompleted()
    if let err = cb.error { print("bake:", err) }
    return tex
}
let sideTex = bakeMaps(Shapes.side, domain: [-2.5, -0.25, 5.1, 2.4], step: 0.0035)
let faceTex = bakeMaps(Shapes.face, domain: [-1.25, -0.25, 2.5, 2.8], step: 0.0025)

if meshMode {
    var u = Uniforms(); u.paint = SIMD4(0.80, 0.81, 0.82, 0)
    exportMesh(lib: lib, dev: dev, queue: queue, side: sideTex, face: faceTex, uniforms: u, step: (args.count > 4 ? Float(args[4])! : 10) / 1000, to: args[3])
    exit(0)
}

func encode(_ x: Float) -> Float {      // epaule douce puis courbe sRGB
    let e = x * 0.92, k: Float = 0.62
    let y = e < k ? e : k + (1 - k) * (1 - exp(-(e - k) / (1 - k)))
    let c = min(max(y, 0), 1)
    return c <= 0.0031308 ? 12.92 * c : 1.055 * pow(c, 1 / 2.4) - 0.055
}
func writePNG(_ px: [UInt8], _ path: String) {
    let info = CGBitmapInfo(rawValue: CGImageAlphaInfo.last.rawValue)
    let img = CGImage(width: size, height: size, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: size * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!,
                      bitmapInfo: info, provider: CGDataProvider(data: Data(px) as CFData)!, decode: nil, shouldInterpolate: false, intent: .defaultIntent)!
    let dst = CGImageDestinationCreateWithURL(URL(fileURLWithPath: path) as CFURL, UTType.png.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(dst, img, nil); CGImageDestinationFinalize(dst)
}
func layer(_ b: UnsafeMutablePointer<SIMD4<Float>>, total: Float) -> [UInt8] {
    var px = [UInt8](repeating: 0, count: size * size * 4)
    for i in 0..<size * size where b[i].w > 0 {
        let v = b[i]
        for c in 0..<3 { px[i * 4 + c] = UInt8(encode(v[c] / v.w) * 255 + 0.5) }
        px[i * 4 + 3] = UInt8(min(v.w / total, 1) * 255 + 0.5)
    }
    return px
}

/// Filtre bilateral sur les valeurs deja encodees : lisse le grain, garde les contours (et allege beaucoup les PNG).
func denoise(_ px: [UInt8], radius r: Int, range: Float, channels: [Int]) -> [UInt8] {
    var out = px
    let n = size, lut = (0..<256).map { exp(-Float($0 * $0) / (2 * range * range)) }
    let spatial = (-r...r).map { exp(-Float($0 * $0) / Float(r * r)) }
    out.withUnsafeMutableBufferPointer { o in
        let dst = UnsafeMutablePointer(o.baseAddress!)
        px.withUnsafeBufferPointer { q in
            let src = q.baseAddress!
            DispatchQueue.concurrentPerform(iterations: n) { y in
                for x in 0..<n {
                    let i = (y * n + x) * 4, a = src[i + 3]
                    if a == 0 && !channels.contains(3) { continue }
                    var sum = SIMD4<Float>(), w: Float = 0
                    for dy in max(-r, -y)...min(r, n - 1 - y) { for dx in max(-r, -x)...min(r, n - 1 - x) {
                        let j = i + (dy * n + dx) * 4
                        var d = 0
                        for c in 0..<4 { d = max(d, abs(Int(src[j + c]) - Int(src[i + c]))) }
                        let k = lut[d] * spatial[dy + r] * spatial[dx + r]
                        sum += k * SIMD4(Float(src[j]), Float(src[j + 1]), Float(src[j + 2]), Float(src[j + 3])); w += k
                    } }
                    for c in channels { dst[i + c] = UInt8(sum[c] / w + 0.5) }
                }
            }
        }
    }
    return out
}

/// Halo lumineux : parties emissives floutees a deux echelles, en alpha droit.
func halo(_ b: UnsafeMutablePointer<SIMD4<Float>>, total: Float, strength: Float) -> [UInt8] {
    func blur(_ src: [SIMD4<Float>], _ r: Int) -> [SIMD4<Float>] {
        var a = src, t = src
        let k = 1 / Float(2 * r + 1)
        for _ in 0..<3 {
            for y in 0..<size {
                var s = SIMD4<Float>()
                for x in -r..<size { if x + r < size { s += a[y * size + x + r] }; if x - r - 1 >= 0 { s -= a[y * size + x - r - 1] }; if x >= 0 { t[y * size + x] = s * k } }
            }
            for x in 0..<size {
                var s = SIMD4<Float>()
                for y in -r..<size { if y + r < size { s += t[(y + r) * size + x] }; if y - r - 1 >= 0 { s -= t[(y - r - 1) * size + x] }; if y >= 0 { a[y * size + x] = s * k } }
            }
        }
        return a
    }
    let src = (0..<size * size).map { i -> SIMD4<Float> in let c = b[i] / total; return max(c.x, max(c.y, c.z)) > 0.75 ? simd_min(c, SIMD4(repeating: 3)) : SIMD4() }
    let n = blur(src, size / 110), w = blur(src, size / 26)
    var px = [UInt8](repeating: 0, count: size * size * 4)
    for i in 0..<size * size {
        let c = n[i] * 0.30 + w[i] * 0.95, m = max(c.x, max(c.y, c.z))
        guard m > 0.002 else { continue }
        for k in 0..<3 { px[i * 4 + k] = UInt8(min(max(pow(c[k] / m, 1 / 2.2), 0), 1) * 255) }
        px[i * 4 + 3] = UInt8((1 - exp(-m * 1.1)) * 0.80 * strength * 255 + 0.5)
    }
    return px
}

for theme in themes { for v in views {
    let outDir = "\(outDir)/\(theme.name)"
    try? FileManager.default.createDirectory(atPath: outDir, withIntermediateDirectories: true)
    let start = Date()
    var u = Uniforms()
    let az = v.azimuth * .pi / 180, el = v.elevation * .pi / 180
    let c = SIMD3<Float>(cos(el) * cos(az), cos(el) * sin(az), sin(el)), f = -c
    let right = simd_normalize(simd_cross(f, SIMD3(0, 0, 1))), up = simd_cross(right, f)
    let roll = v.roll * .pi / 180, r2 = right * cos(roll) + up * sin(roll), u2 = up * cos(roll) - right * sin(roll)
    let half = tan(v.fov * .pi / 360), dist = v.span / 2 / half
    u.camPos = SIMD4(v.target + c * dist, 0); u.camRight = SIMD4(r2, 0); u.camUp = SIMD4(u2, 0); u.camFwd = SIMD4(f, half)
    let ka = az - v.keyOffset * .pi / 180, ke: Float = 52 * .pi / 180
    u.keyDir = SIMD4(cos(ke) * cos(ka), cos(ke) * sin(ka), sin(ke), 0.16)
    u.ground = SIMD4(theme.day, 0); u.paint = SIMD4(0.80, 0.81, 0.82, 0)
    u.envAz = az; u.shift = v.shift; u.key = v.key

    func accumulate(_ size: Int, _ spp: Int) -> ([UnsafeMutablePointer<SIMD4<Float>>], [MTLBuffer], Float) {
        u.width = UInt32(size); u.height = UInt32(size); u.spp = 4
        let bufs = (0..<4).map { _ in dev.makeBuffer(length: size * size * 16, options: .storageModeShared)! }
        let frames = max(1, spp / Int(u.spp))
        for k in 0..<frames {
            u.frame = UInt32(k + 1)
            let cb = queue.makeCommandBuffer()!, e = cb.makeComputeCommandEncoder()!
            e.setComputePipelineState(render); e.setTexture(sideTex, index: 0); e.setTexture(faceTex, index: 1)
            e.setBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 0)
            for (i, b) in bufs.enumerated() { e.setBuffer(b, offset: 0, index: i + 1) }
            e.dispatchThreads(MTLSize(width: size, height: size, depth: 1), threadsPerThreadgroup: MTLSize(width: 8, height: 8, depth: 1))
            e.endEncoding(); cb.commit(); cb.waitUntilCompleted()
            if let err = cb.error { print("render:", err); exit(1) }
        }
        return (bufs.map { $0.contents().bindMemory(to: SIMD4<Float>.self, capacity: size * size) }, bufs, Float(frames) * Float(u.spp))
    }

    if let fill = v.fill {      // cadrage : on zoome et on decentre sans changer la perspective
        for _ in 0..<2 {
            let n = 256, (p, keep, _) = accumulate(n, 4)
            var lo = SIMD2<Float>(1, 1), hi = SIMD2<Float>(0, 0)
            for i in 0..<n * n where p[0][i].w > 1 {
                let q = SIMD2(Float(i % n) + 0.5, Float(i / n) + 0.5) / Float(n)
                lo = simd_min(lo, q); hi = simd_max(hi, q)
            }
            _ = keep
            let zoom = fill / max(hi.x - lo.x, hi.y - lo.y), mid = (lo + hi) / 2
            // ndc du centre du cadre, hors decentrement courant
            let c = SIMD2(mid.x * 2 - 1, 1 - mid.y * 2) - u.shift
            u.camFwd.w /= zoom
            u.shift = SIMD2(v.center.x * 2 - 1, 1 - v.center.y * 2) - c * zoom
        }
    }
    for night in [false, true] {
        u.night = night ? 1 : 0; u.lightsOn = u.night
        u.accent = SIMD4(theme.accent, v.trim ? 1 : 0); u.ground = SIMD4(night ? theme.night : theme.day, 0)
        let (p, keep, total) = accumulate(size, spp)
        let base = "\(outDir)/\(v.name)-\(night ? "nuit" : "jour")"
        writePNG(denoise(layer(p[0], total: total), radius: 4, range: 7, channels: [0, 1, 2]), base + "-fourgon.png")
        writePNG(denoise(layer(p[1], total: total), radius: 4, range: 7, channels: [0, 1, 2]), base + "-vitres.png")
        if night { writePNG(halo(p[2], total: total, strength: v.glow), "\(outDir)/\(v.name)-halo.png") } else {
            var px = [UInt8](repeating: 0, count: size * size * 4)
            for i in 0..<size * size {
                let s = p[3][i], hidden = min(p[0][i].w / total, 1)
                let shade = s.x > 0 ? min(max(1 - s.y / s.x, 0) * 0.85, 1) : 0
                px[i * 4 + 3] = UInt8((s.w > 0 ? shade : hidden * 0.5) * 255 + 0.5)
            }
            writePNG(denoise(px, radius: 5, range: 12, channels: [3]), "\(outDir)/\(v.name)-ombre.png")
        }
        _ = keep
    }
    print(String(format: "%@ %@  %.1f s", theme.name, v.name, Date().timeIntervalSince(start)))
} }
