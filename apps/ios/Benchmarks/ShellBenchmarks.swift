import XCTest

/// The iOS side of the shell benchmarks; scenario for scenario the
/// counterpart of apps/android/benchmark ShellBenchmarks.kt. Hitch figures
/// come from the app's own animation signposts (`PerfSignposts`) and UIKit's
/// scroll and navigation signposts; time to content from the
/// `launch_to_content_ms` log line, which scripts/ios-benchmark.sh collects.
@MainActor
final class ShellBenchmarks: XCTestCase {
    private let app = XCUIApplication()

    private static let startupIterations = 10
    private static let frameIterations = 5
    private static let pageTurns = 15

    private static func signpost(_ name: String) -> XCTOSSignpostMetric {
        XCTOSSignpostMetric(subsystem: "app.inkuna.ios", category: "perf", name: name)
    }

    /// Each iteration relaunches the app and runs its setup before the
    /// measured window opens, as Macrobenchmark's setupBlock does.
    private func frameOptions() -> XCTMeasureOptions {
        let options = XCTMeasureOptions()
        options.iterationCount = Self.frameIterations
        options.invocationOptions = [.manuallyStart]
        return options
    }

    override func setUp() {
        continueAfterFailure = false
    }

    func testStartupCold() {
        let options = XCTMeasureOptions()
        options.iterationCount = Self.startupIterations
        measure(metrics: [XCTApplicationLaunchMetric()], options: options) {
            app.launch()
            app.tabBars.buttons[Ui.tabTonight].await()
            // Leave time for the content-ready line, two frames after the
            // shelf answers.
            Thread.sleep(forTimeInterval: 1)
        }
    }

    func testLibraryScroll() {
        measure(
            metrics: [XCTOSSignpostMetric.scrollingAndDecelerationMetric, XCTMemoryMetric(application: app)],
            options: frameOptions()
        ) {
            app.relaunchToTonight()
            app.selectTab(Ui.tabLibrary)
            app.shelfRows.firstMatch.await()
            startMeasuring()
            app.flingLibrary()
        }
    }

    func testTabSwitch() {
        measure(metrics: [Self.signpost("TabSwitch")], options: frameOptions()) {
            app.relaunchToTonight()
            startMeasuring()
            for _ in 0..<2 {
                for tab in [Ui.tabLibrary, Ui.tabSearch, Ui.tabStats, Ui.tabTonight] {
                    app.selectTab(tab)
                }
            }
        }
    }

    func testBookDetailPushPop() {
        measure(metrics: [XCTOSSignpostMetric.navigationTransitionMetric], options: frameOptions()) {
            app.relaunchToTonight()
            app.selectTab(Ui.tabLibrary)
            app.shelfRows.firstMatch.await()
            startMeasuring()
            for round in 0..<3 {
                // The first few rows on screen, whichever books sort there.
                let rows = app.shelfRows.allElementsBoundByIndex
                    .filter(\.isHittable)
                    .sorted { $0.frame.minY < $1.frame.minY }
                rows[round].tap()
                app.staticTexts[Ui.contents].await()
                app.buttons[Ui.back].await().tap()
                app.shelfRows.firstMatch.await()
            }
        }
    }

    func testReaderPageTurnsLatin() { pageTurns(Ui.latinBook) }

    func testReaderPageTurnsCjk() { pageTurns(Ui.cjkBook) }

    private func pageTurns(_ fragment: String) {
        measure(metrics: [Self.signpost("PageTurn"), XCTMemoryMetric(application: app)], options: frameOptions()) {
            app.relaunchToTonight()
            app.openReader(fragment)
            startMeasuring()
            for _ in 0..<Self.pageTurns { app.swipeToNextPage() }
        }
    }
}
