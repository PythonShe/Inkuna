import XCTest

/// Every scenario drives the app by what a reader sees (tab labels, button
/// text, a book row's title in the default list layout), as the Android
/// suite in apps/android/benchmark does, so both shells run the same
/// interactions.
enum Ui {
    static let tabTonight = "Tonight"
    static let tabLibrary = "Library"
    static let tabSearch = "Search"
    static let tabStats = "Stats"
    static let keepReading = "Keep reading"
    static let contents = "Contents"
    static let back = "Back"
    static let searchPlaceholder = "Search your library"
    /// The reader footer ("p. 3 of 668 · 0%") appears once the first page
    /// is laid out.
    static let pageFooterPrefix = "p. "
    /// The synthetic shelf's titles (apps/android/benchmark ShelfFixtures).
    static let shelfTitlePrefix = "Shelf Book"

    /// Book title fragments for the reader scenarios, overridable with the
    /// `INKUNA_BENCH_LATIN_BOOK` / `INKUNA_BENCH_CJK_BOOK` environment.
    static var latinBook: String { environment("INKUNA_BENCH_LATIN_BOOK", "Ayckbourn") }
    // By the author's Latin name, as on Android: 名士风流 by Beauvoir.
    static var cjkBook: String { environment("INKUNA_BENCH_CJK_BOOK", "Beauvoir") }

    private static func environment(_ name: String, _ fallback: String) -> String {
        ProcessInfo.processInfo.environment[name] ?? fallback
    }
}

let waitSeconds: TimeInterval = 15

@MainActor
extension XCUIElement {
    @discardableResult
    func await(_ timeout: TimeInterval = waitSeconds, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        if !waitForExistence(timeout: timeout) {
            XCTFail("Timed out after \(timeout)s waiting for \(self)", file: file, line: line)
        }
        return self
    }
}

@MainActor
extension XCUIApplication {
    /// A fresh process at the first tab with content, for the frame
    /// scenarios' setup.
    func relaunchToTonight() {
        terminate()
        launch()
        tabBars.buttons[Ui.tabTonight].await()
    }

    func selectTab(_ label: String) {
        tabBars.buttons[label].await().tap()
    }

    /// Book rows of the synthetic shelf, top to bottom.
    var shelfRows: XCUIElementQuery {
        descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", Ui.shelfTitlePrefix))
    }

    /// Filters the library down to [fragment] and opens its detail page.
    func openDetail(_ fragment: String) {
        selectTab(Ui.tabLibrary)
        let field = textFields.matching(NSPredicate(format: "placeholderValue == %@", Ui.searchPlaceholder)).firstMatch
        field.await().tap()
        field.typeText(fragment)
        descendants(matching: .any)
            .matching(NSPredicate(format: "label CONTAINS %@ AND elementType != %d", fragment, XCUIElement.ElementType.textField.rawValue))
            .firstMatch.await().tap()
        staticTexts[Ui.contents].await()
    }

    func openReader(_ fragment: String) {
        openDetail(fragment)
        buttons[Ui.keepReading].await().tap()
        staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", Ui.pageFooterPrefix)).firstMatch.await(30)
        // Let the first page's layout and the push transition settle so the
        // measured window holds only page turns.
        Thread.sleep(forTimeInterval: 1)
    }

    /// A drag page turn across the middle of the page, as a thumb does it
    /// (Android: 4/5 to 1/5 of the width at mid-height).
    func swipeToNextPage() {
        let from = coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5))
        let to = coordinate(withNormalizedOffset: CGVector(dx: 0.2, dy: 0.5))
        from.press(forDuration: 0.01, thenDragTo: to, withVelocity: .fast, thenHoldForDuration: 0)
    }

    func flingLibrary() {
        let list = collectionViews.firstMatch.await()
        for _ in 0..<3 { list.swipeUp(velocity: .fast) }
        for _ in 0..<3 { list.swipeDown(velocity: .fast) }
    }
}
