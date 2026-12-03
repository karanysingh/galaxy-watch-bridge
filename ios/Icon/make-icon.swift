// Draws the Watch Bridge app icon: a round watch and a phone linked by dots.
// Usage (from ios/): swift Icon/make-icon.swift Sources/Assets.xcassets/AppIcon.appiconset
// Writes icon.png (opaque, light), icon-dark.png and icon-tinted.png (transparent) at 1024×1024.
import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

enum Variant: CaseIterable {
    case light, dark, tinted

    var file: String {
        switch self {
        case .light: "icon.png"
        case .dark: "icon-dark.png"
        case .tinted: "icon-tinted.png"
        }
    }
}

func rgb(_ hex: UInt32, _ alpha: CGFloat = 1) -> CGColor {
    CGColor(
        srgbRed: CGFloat((hex >> 16) & 0xFF) / 255,
        green: CGFloat((hex >> 8) & 0xFF) / 255,
        blue: CGFloat(hex & 0xFF) / 255,
        alpha: alpha
    )
}

struct Palette {
    let foreground: CGColor
    let strap: CGColor
    let dots: CGColor

    static func of(_ v: Variant) -> Palette {
        switch v {
        case .light: Palette(foreground: rgb(0xFFFFFF), strap: rgb(0xFFFFFF, 0.30), dots: rgb(0x9FF5DC))
        case .dark: Palette(foreground: rgb(0xCFE0FF), strap: rgb(0xCFE0FF, 0.30), dots: rgb(0x5EE6C4))
        case .tinted: Palette(foreground: rgb(0xFFFFFF), strap: rgb(0xFFFFFF, 0.45), dots: rgb(0xBDBDBD))
        }
    }
}

let size = 1024
let s = CGFloat(size)

func render(_ variant: Variant, into directory: URL) throws {
    let space = CGColorSpace(name: CGColorSpace.sRGB)!
    // The main icon must have no alpha channel (App Store rule); dark and tinted are transparent.
    let info: CGImageAlphaInfo = variant == .light ? .noneSkipLast : .premultipliedLast
    guard let ctx = CGContext(
        data: nil, width: size, height: size, bitsPerComponent: 8, bytesPerRow: 0,
        space: space, bitmapInfo: info.rawValue
    ) else { throw NSError(domain: "icon", code: 1) }

    // Top-left origin, y down.
    ctx.translateBy(x: 0, y: s)
    ctx.scaleBy(x: 1, y: -1)

    if variant == .light {
        let gradient = CGGradient(colorsSpace: space, colors: [rgb(0x3B3FD8), rgb(0x2C6FE0), rgb(0x14B8A6)] as CFArray, locations: [0, 0.5, 1])!
        ctx.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: s, y: s), options: [])
        // Soft light from the top left.
        let glow = CGGradient(colorsSpace: space, colors: [rgb(0xFFFFFF, 0.22), rgb(0xFFFFFF, 0)] as CFArray, locations: [0, 1])!
        ctx.drawRadialGradient(glow, startCenter: CGPoint(x: 220, y: 160), startRadius: 0, endCenter: CGPoint(x: 220, y: 160), endRadius: 700, options: [])
    } else {
        ctx.clear(CGRect(x: 0, y: 0, width: s, height: s))
    }

    let p = Palette.of(variant)
    ctx.setLineCap(.round)
    ctx.setLineJoin(.round)

    // Watch: straps, bezel ring, hands at 10:10.
    let watch = CGPoint(x: 300, y: 512)
    let radius: CGFloat = 172
    let ring: CGFloat = 44
    ctx.setFillColor(p.strap)
    for top in [true, false] {
        let y = top ? watch.y - radius - 170 : watch.y + radius - 10
        let strap = CGRect(x: watch.x - 90, y: y, width: 180, height: 180)
        ctx.addPath(CGPath(roundedRect: strap, cornerWidth: 36, cornerHeight: 36, transform: nil))
        ctx.fillPath()
    }
    ctx.setStrokeColor(p.foreground)
    ctx.setLineWidth(ring)
    ctx.strokeEllipse(in: CGRect(x: watch.x - radius, y: watch.y - radius, width: radius * 2, height: radius * 2))

    func hand(_ degrees: CGFloat, _ length: CGFloat, _ width: CGFloat) {
        let a = degrees * .pi / 180
        ctx.setLineWidth(width)
        ctx.move(to: watch)
        ctx.addLine(to: CGPoint(x: watch.x + length * sin(a), y: watch.y - length * cos(a)))
        ctx.strokePath()
    }
    hand(300, 78, 26) // hour hand at 10
    hand(60, 112, 26) // minute hand at 2
    ctx.setFillColor(p.foreground)
    ctx.fillEllipse(in: CGRect(x: watch.x - 20, y: watch.y - 20, width: 40, height: 40))

    // Phone: rounded outline with a pill at the top.
    let phone = CGRect(x: 640, y: 292, width: 240, height: 440)
    ctx.setLineWidth(40)
    ctx.addPath(CGPath(roundedRect: phone, cornerWidth: 64, cornerHeight: 64, transform: nil))
    ctx.strokePath()
    let pill = CGRect(x: phone.midX - 40, y: phone.minY + 44, width: 80, height: 22)
    ctx.addPath(CGPath(roundedRect: pill, cornerWidth: 11, cornerHeight: 11, transform: nil))
    ctx.fillPath()

    // The link between them.
    ctx.setFillColor(p.dots)
    for x: CGFloat in [519, 557, 595] {
        ctx.fillEllipse(in: CGRect(x: x - 16, y: 512 - 16, width: 32, height: 32))
    }

    let url = directory.appendingPathComponent(variant.file)
    guard let image = ctx.makeImage(),
          let out = CGImageDestinationCreateWithURL(url as CFURL, UTType.png.identifier as CFString, 1, nil)
    else { throw NSError(domain: "icon", code: 2) }
    CGImageDestinationAddImage(out, image, nil)
    guard CGImageDestinationFinalize(out) else { throw NSError(domain: "icon", code: 3) }
    print("wrote \(url.path)")
}

let directory = URL(fileURLWithPath: CommandLine.arguments.dropFirst().first ?? ".")
try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
for variant in Variant.allCases {
    try render(variant, into: directory)
}
