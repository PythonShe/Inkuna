import XCTest

/// Not a benchmark: walks onboarding once after scripts/ios-benchmark.sh
/// has reset the app and imported the seed books, so the suites start on
/// the tabs like a returning reader (Android: SeedLibrary.kt).
@MainActor
final class SeedLibrary: XCTestCase {
    func testOnboard() {
        let app = XCUIApplication()
        app.launch()
        app.buttons["Begin"].await().tap()
        app.buttons["Continue"].await().tap()
        app.tabBars.buttons[Ui.tabTonight].await()
        app.selectTab(Ui.tabLibrary)
        app.shelfRows.firstMatch.await()
        app.terminate()
    }
}
