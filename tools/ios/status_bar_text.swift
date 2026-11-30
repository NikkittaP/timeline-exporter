// Prints the text in the status bar of a simulator screenshot, one line per
// piece the Vision framework recognises: "9:41 AM", "Wed Jul 1", ...
//
//   xcrun swift tools/ios/status_bar_text.swift shot.png
//
// store_screenshots.sh reads it to check that the iPad's status bar shows the
// date it asked for: simctl took "2026-07-01T09:41:00.000Z" and drew
// "Sat Jul 1" (2026-07-01 is a Wednesday).
import Foundation
import ImageIO
import Vision

guard CommandLine.arguments.count == 2,
      let source = CGImageSourceCreateWithURL(URL(fileURLWithPath: CommandLine.arguments[1]) as CFURL, nil),
      let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
    FileHandle.standardError.write("usage: status_bar_text.swift <screenshot.png>\n".data(using: .utf8)!)
    exit(2)
}
// The status bar is the top few percent of the screen, whichever way it is turned.
let strip = CGRect(x: 0, y: 0, width: image.width, height: max(40, image.height * 5 / 100))
guard let top = image.cropping(to: strip) else { exit(1) }
let request = VNRecognizeTextRequest()
request.recognitionLevel = .accurate
request.usesLanguageCorrection = false
try VNImageRequestHandler(cgImage: top).perform([request])
for observation in request.results ?? [] {
    if let text = observation.topCandidates(1).first?.string { print(text) }
}
