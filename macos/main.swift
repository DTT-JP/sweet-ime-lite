import AppKit
import Carbon
import InputMethodKit

private func inputSourceID(_ bundle: Bundle) -> String? {
    guard let bundleID = bundle.bundleIdentifier,
        let connection = bundle.object(forInfoDictionaryKey: "InputMethodConnectionName") as? String,
        let modes = bundle.object(forInfoDictionaryKey: "ComponentInputModeDict") as? [String: Any],
        let sourceID = (modes["tsVisibleInputModeOrderedArrayKey"] as? [String])?.first,
        let mode = (modes["tsInputModeListKey"] as? [String: Any])?[sourceID] as? [String: Any]
    else { return nil }
    let valid =
        bundleID.contains(".inputmethod.")
        && connection == bundleID + "_Connection"
        && sourceID.hasPrefix(bundleID + ".")
        && mode["TISInputSourceID"] as? String == sourceID
        && mode["TISIntendedLanguage"] as? String == "ja"
        && mode["tsInputModeScriptKey"] as? String == "smJapanese"
        && (mode["tsInputModeIsVisibleKey"] as? Bool) == true
    return valid ? sourceID : nil
}

private func checkInputSource(_ bundle: Bundle) -> Int32 {
    guard let sourceID = inputSourceID(bundle) else {
        fputs("Sweet IME has invalid input source metadata.\n", stderr)
        return EXIT_FAILURE
    }
    let filter = [kTISPropertyInputSourceID as String: sourceID] as CFDictionary
    func count(_ includeAllInstalled: Bool) -> Int {
        guard let list = TISCreateInputSourceList(filter, includeAllInstalled) else { return 0 }
        return CFArrayGetCount(list.takeRetainedValue())
    }
    if count(true) == 0 {
        fputs("\(sourceID) is missing from this login session.\n", stderr)
        return EXIT_FAILURE
    }
    print("\(sourceID) is \(count(false) > 0 ? "registered and enabled" : "registered but disabled").")
    return EXIT_SUCCESS
}

/// Converts かな through the bridge and checks the window placement.
private func smokeTest(_ bundle: Bundle) -> Int32 {
    let controllerClass = bundle.object(forInfoDictionaryKey: "InputMethodServerControllerClass") as? String
    guard inputSourceID(bundle) != nil,
        let controllerClass, NSClassFromString(controllerClass) is IMKInputController.Type
    else {
        fputs("Sweet IME has invalid input source metadata or controller class.\n", stderr)
        return EXIT_FAILURE
    }
    guard let context = sweet_macos_new() else { return EXIT_FAILURE }
    defer { sweet_macos_free(context) }
    for key in "kana".utf8 {
        // Letters use their upper-case virtual key, as virtualKey() reports them.
        if !sweet_macos_key(context, UInt16(key - 0x20), UInt32(key), 0) { return EXIT_FAILURE }
    }
    _ = sweet_macos_key(context, 0x20, 0x20, 0)
    var converted = false
    if let state = snapshot(context) {
        let candidates = state.candidates
        converted = candidates.contains("仮名") && state.selected == 0 && state.footer?.hasPrefix("1 / ") == true
        var row = 1
        while converted && row <= 2 {
            converted = row < candidates.count && sweet_macos_key(context, 0x09, 0, 0)
            guard converted, let next = snapshot(context) else {
                converted = false
                break
            }
            converted = next.candidates == candidates && next.selected == row && next.preedit == candidates[row]
            row += 1
        }
    }

    let screen = NSRect(x: 100, y: 50, width: 800, height: 600)
    let anchor = NSRect(x: 850, y: 64, width: 1, height: 20)
    let small = candidatePanelFrame(
        size: candidatePanelSize(textWidth: 60, rows: 2, footer: true), anchor: anchor, screen: screen)
    let large = candidatePanelFrame(
        size: candidatePanelSize(textWidth: 200, rows: 8, footer: true), anchor: anchor, screen: screen)
    let fitted =
        small.height < large.height && small.width < large.width && small.minY >= anchor.maxY
        && screen.contains(small) && screen.contains(large)
    if !converted || !fitted { fputs("Candidate selection or geometry smoke test failed.\n", stderr) }
    return converted && fitted ? EXIT_SUCCESS : EXIT_FAILURE
}

private func run() -> Int32 {
    let bundle = Bundle.main
    let arguments = CommandLine.arguments
    if arguments.count == 2 && arguments[1] == "--check-input-source" {
        return checkInputSource(bundle)
    }
    if arguments.count == 3 && arguments[1] == "--candidate-panel-preview" {
        // The process starts on the main thread.
        let ok = MainActor.assumeIsolated { candidatePanelPreview(path: arguments[2]) }
        return ok ? EXIT_SUCCESS : EXIT_FAILURE
    }
    guard let dictionary = bundle.path(forResource: "system", ofType: "dict"),
        sweet_macos_load((dictionary as NSString).fileSystemRepresentation)
    else {
        NSLog("Sweet IME could not load system.dict")
        return EXIT_FAILURE
    }
    if arguments.count == 2 && arguments[1] == "--smoke-test" {
        return smokeTest(bundle)
    }
    _ = NSApplication.shared
    let connection = bundle.object(forInfoDictionaryKey: "InputMethodConnectionName") as? String
    guard let server = IMKServer(name: connection, bundleIdentifier: bundle.bundleIdentifier) else {
        return EXIT_FAILURE
    }
    withExtendedLifetime(server) {
        NSApp.run()
    }
    return EXIT_SUCCESS
}

exit(run())
