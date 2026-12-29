// Exports the images the apps need from the Icon Composer layers in Design/AppIcon:
// the Android launcher icons, the previews of the iOS icon picker and the van on a transparent background.
// Run from the repository root after Design/AppIcon/build.sh: swift scripts/export-artwork.swift
import AppKit

let root = URL(filePath: FileManager.default.currentDirectoryPath)
let icons = root.appending(path: "Design/AppIcon/icons")
let androidRes = root.appending(path: "Android/app/src/main/res")
let iosVan = root.appending(path: "iOS/ZEPilot/Assets.xcassets/Van.imageset")
let sRGB = CGColorSpace(name: CGColorSpace.sRGB)!

func image(_ url: URL) -> CGImage {
    guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
          let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
        fatalError("Cannot read \(url.path)")
    }
    return image
}

func canvas(_ width: Int, _ height: Int, draw: (CGContext) -> Void) -> CGImage {
    let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                            space: sRGB, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    context.interpolationQuality = .high
    draw(context)
    return context.makeImage()!
}

func write(_ image: CGImage, to url: URL) {
    try! FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    let destination = CGImageDestinationCreateWithURL(url as CFURL, "public.png" as CFString, 1, nil)!
    CGImageDestinationAddImage(destination, image, nil)
    guard CGImageDestinationFinalize(destination) else { fatalError("Cannot write \(url.path)") }
}

/// The layers of an icon, back to front, flattened on a transparent background.
func layers(of icon: String, night: Bool, shadow: Bool) -> CGImage {
    let assets = icons.appending(path: "\(icon).icon/Assets")
    let suffix = night ? "nuit" : "jour"
    let size = CGRect(x: 0, y: 0, width: 1024, height: 1024)
    return canvas(1024, 1024) { context in
        if shadow { context.draw(image(assets.appending(path: "ombre.png")), in: size) }
        context.draw(image(assets.appending(path: "fourgon-\(suffix).png")), in: size)
        context.draw(image(assets.appending(path: "vitres-\(suffix).png")), in: size)
        if night {
            context.setBlendMode(.plusLighter)
            context.draw(image(assets.appending(path: "halo.png")), in: size)
        }
    }
}

/// The smallest rectangle holding every visible pixel, in image coordinates (origin at the top left).
func visibleBounds(_ image: CGImage) -> CGRect {
    let width = image.width, height = image.height
    var pixels = [UInt8](repeating: 0, count: width * height * 4)
    let context = CGContext(data: &pixels, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                            space: sRGB, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
    var minX = width, minY = height, maxX = 0, maxY = 0
    for y in 0..<height {
        for x in 0..<width where pixels[(y * width + x) * 4 + 3] > 12 {
            minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
        }
    }
    return CGRect(x: minX, y: minY, width: maxX - minX + 1, height: maxY - minY + 1)
}

// Android launcher icons. An adaptive icon is 108 dp wide, of which the launcher shows the
// middle 72 dp: the artwork fills those, so nothing the icon was framed for is cut off.
let names = ["Avant34", "Face", "Profil", "Arriere34", "Plongee", "Regard"]
for name in names {
    for theme in ["", "Jaune"] {
        for night in [false, true] {
            let art = layers(of: "ZEPilot\(name)\(theme)", night: night, shadow: true)
            let foreground = canvas(432, 432) { $0.draw(art, in: CGRect(x: 72, y: 72, width: 288, height: 288)) }
            let folder = night ? "drawable-night-nodpi" : "drawable-nodpi"
            let file = "ic_launcher_\(name.lowercased())\(theme.isEmpty ? "" : "_jaune")_art.png"
            write(foreground, to: androidRes.appending(path: "\(folder)/\(file)"))
        }
    }
}

// The monochrome layer of themed icons: the outline of the van with the windows cut out.
for name in names {
    let assets = icons.appending(path: "ZEPilot\(name).icon/Assets")
    let art = CGRect(x: 72, y: 72, width: 288, height: 288)
    let outline = canvas(432, 432) { context in
        context.draw(image(assets.appending(path: "fourgon-jour.png")), in: art)
        context.setBlendMode(.sourceIn)
        context.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: 432, height: 432))
        context.setBlendMode(.destinationOut)
        context.draw(image(assets.appending(path: "vitres-jour.png")), in: art)
    }
    write(outline, to: androidRes.appending(path: "drawable-nodpi/ic_launcher_\(name.lowercased())_mono.png"))
}

// The van of the Overview screen, cropped to its outline. Day and night share the day crop,
// so the van does not move when the appearance changes.
let day = layers(of: "ZEPilotAvant34", night: false, shadow: false)
let night = layers(of: "ZEPilotAvant34", night: true, shadow: false)
let crop = visibleBounds(day).insetBy(dx: -24, dy: -16).intersection(CGRect(x: 0, y: 0, width: 1024, height: 1024))
for (art, iosName, folder) in [(day, "Van.png", "drawable-nodpi"), (night, "Van-Dark.png", "drawable-night-nodpi")] {
    let van = art.cropping(to: crop)!
    write(van, to: iosVan.appending(path: iosName))
    write(van, to: androidRes.appending(path: "\(folder)/van.png"))
}
// The choices of the iOS icon picker, 60 points wide. iOS gives no way to read an app's own icons.
let assetCatalog = root.appending(path: "iOS/ZEPilot/Assets.xcassets/IconPreviews")
try! FileManager.default.createDirectory(at: assetCatalog, withIntermediateDirectories: true)
try! Data(#"{"info":{"author":"xcode","version":1}}"#.utf8).write(to: assetCatalog.appending(path: "Contents.json"))
for name in names.flatMap({ ["ZEPilot\($0)", "ZEPilot\($0)Jaune"] }) {
    let set = assetCatalog.appending(path: "\(name)Preview.imageset")
    for (appearance, file) in [("Default", "preview.png"), ("Dark", "preview-dark.png")] {
        let preview = image(root.appending(path: "Design/AppIcon/previews/\(name)-\(appearance).png"))
        write(canvas(180, 180) { $0.draw(preview, in: CGRect(x: 0, y: 0, width: 180, height: 180)) }, to: set.appending(path: file))
    }
    let contents = """
    {
      "images" : [
        { "filename" : "preview.png", "idiom" : "universal", "scale" : "3x" },
        { "appearances" : [{ "appearance" : "luminosity", "value" : "dark" }],
          "filename" : "preview-dark.png", "idiom" : "universal", "scale" : "3x" }
      ],
      "info" : { "author" : "xcode", "version" : 1 }
    }

    """
    try! Data(contents.utf8).write(to: set.appending(path: "Contents.json"))
}
print("Exported \(names.count * 4) launcher images, \(names.count * 4) icon previews and the van (\(Int(crop.width)) × \(Int(crop.height)))")
