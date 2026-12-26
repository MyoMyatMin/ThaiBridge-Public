import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

let target = URL(fileURLWithPath: CommandLine.arguments[1])
// Write the PNG-based ICNS representations directly rather than relying on iconutil.
let representations: [(type: String, width: Int)] = [
    ("ic04", 16), ("ic11", 32), ("ic05", 32), ("ic12", 64), ("ic07", 128),
    ("ic13", 256), ("ic08", 256), ("ic14", 512), ("ic09", 512), ("ic10", 1024)
]
func length(_ value: Int) -> Data {
    var bigEndian = UInt32(value).bigEndian
    return withUnsafeBytes(of: &bigEndian) { Data($0) }
}
var contents = Data()
for (type, width) in representations {
    let context = CGContext(data: nil, width: width, height: width, bitsPerComponent: 8,
                            bytesPerRow: width * 4, space: CGColorSpaceCreateDeviceRGB(),
                            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    context.scaleBy(x: CGFloat(width) / 100, y: CGFloat(width) / 100)
    context.setFillColor(gray: 0.12, alpha: 1)
    context.addPath(CGPath(roundedRect: CGRect(x: 8, y: 8, width: 84, height: 84),
                           cornerWidth: 20, cornerHeight: 20, transform: nil))
    context.fillPath()
    context.setStrokeColor(gray: 0.96, alpha: 1)
    context.setLineWidth(4.5)
    context.setLineCap(.round)
    context.move(to: CGPoint(x: 23, y: 36))
    context.addQuadCurve(to: CGPoint(x: 77, y: 36), control: CGPoint(x: 50, y: 67))
    context.strokePath()
    for (x, height) in [(36.0, 14.0), (50.0, 22.0), (64.0, 14.0)] {
        context.move(to: CGPoint(x: x, y: 61))
        context.addLine(to: CGPoint(x: x, y: 61 + height / 2))
    }
    context.strokePath()
    let image = NSMutableData()
    let writer = CGImageDestinationCreateWithData(image, UTType.png.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(writer, context.makeImage()!, nil)
    guard CGImageDestinationFinalize(writer) else { fatalError("Could not encode icon.") }
    contents.append(Data(type.utf8))
    contents.append(length(image.length + 8))
    contents.append(image as Data)
}
var icon = Data("icns".utf8)
icon.append(length(contents.count + 8))
icon.append(contents)
try icon.write(to: target, options: .atomic)
