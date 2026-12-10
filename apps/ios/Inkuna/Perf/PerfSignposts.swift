import Darwin
import QuartzCore
import os

/// The marks the benchmark suite (`InkunaBenchmarks`,
/// `scripts/ios-benchmark.sh`) reads, mirroring what the Android shell
/// reports to Macrobenchmark: animation intervals, for `XCTOSSignpostMetric`
/// and for a frame summary per interval, and launch log lines, the
/// counterpart of Android's `reportFullyDrawn`.
///
/// XCTest reports hitches for animation intervals on devices only, so each
/// interval also runs a display-link monitor and logs its frames: how many
/// arrived later than one refresh after the previous, and by how much in
/// total (Apple's hitch time). A display link sees main-thread (commit)
/// hitches, not render-server ones. Cheap enough to stay on in release: the
/// link runs only while an interval is open, never longer than a few
/// seconds.
enum PerfSignposts {
    static let subsystem = "app.inkuna.ios"
    static let category = "perf"

    enum Interval: CaseIterable {
        /// A page turn, from the gesture or tap that starts it to the page
        /// settling.
        case pageTurn
        /// A tab selection, until the frame showing the new tab is on screen.
        case tabSwitch
        /// A library drag, through its deceleration.
        case libraryScroll
        /// An animated push or pop, until the transition completes.
        case navigationTransition

        var name: StaticString {
            switch self {
            case .pageTurn: "PageTurn"
            case .tabSwitch: "TabSwitch"
            case .libraryScroll: "LibraryScroll"
            case .navigationTransition: "NavigationTransition"
            }
        }
    }

    private static let signposter = OSSignposter(subsystem: subsystem, category: category)
    private static let logger = Logger(subsystem: subsystem, category: category)
    private static var open: [Interval: OSSignpostIntervalState] = [:]
    private static var frames: [Interval: FrameStats] = [:]
    private static var monitor: FrameMonitor?
    private static var generation: [Interval: Int] = [:]

    /// The longest an interval may stay open. Some starts have no end (a
    /// drag that snaps back turns no page), and an open interval keeps the
    /// display link running; a library fling, the longest real interval,
    /// lasts about 2.5 s.
    private static let watchdog: Duration = .seconds(5)
    private static var reportedContent = false

    /// Starts an animation interval, closing one of the same kind still open
    /// (a turn chained onto a running turn starts its own interval).
    static func begin(_ interval: Interval) {
        end(interval)
        open[interval] = signposter.beginAnimationInterval(interval.name, id: signposter.makeSignpostID())
        frames[interval] = FrameStats(start: CACurrentMediaTime())
        let current = generation[interval, default: 0] + 1
        generation[interval] = current
        Task { @MainActor in
            try? await Task.sleep(for: watchdog)
            if generation[interval] == current { end(interval) }
        }
        if monitor == nil {
            let monitor = FrameMonitor { delta, refresh in
                for key in frames.keys { frames[key]?.add(delta: delta, refresh: refresh) }
            }
            monitor.start()
            self.monitor = monitor
        }
    }

    static func end(_ interval: Interval) {
        guard let state = open.removeValue(forKey: interval) else { return }
        signposter.endInterval(interval.name, state)
        if let stats = frames.removeValue(forKey: interval) {
            let duration = (CACurrentMediaTime() - stats.start) * 1000
            logger.notice("""
                frames name=\(interval.name, privacy: .public) duration_ms=\(duration, format: .fixed(precision: 1), privacy: .public) \
                frames=\(stats.count, privacy: .public) late=\(stats.late, privacy: .public) \
                hitch_ms=\(stats.hitch * 1000, format: .fixed(precision: 1), privacy: .public) \
                hz=\(stats.refresh > 0 ? 1 / stats.refresh : 0, format: .fixed(precision: 0), privacy: .public)
                """)
        }
        if open.isEmpty {
            monitor?.stop()
            monitor = nil
        }
    }

    /// Ends the interval once the frame carrying the current change is on
    /// screen.
    static func endAfterNextFrame(_ interval: Interval) {
        afterNextFrame { end(interval) }
    }

    /// Logs the time from process start to the app's first code. What
    /// precedes it is the loader's (dyld, and on the simulator dyld_sim);
    /// the benchmark reports content time both from process start and from
    /// here.
    static func appLaunched() {
        guard let start = processStart() else { return }
        let ms = (Date().timeIntervalSince1970 - start) * 1000
        logger.notice("launch_to_app_ms=\(ms, format: .fixed(precision: 1), privacy: .public)")
    }

    /// Logs the time from process start to the first frame with the
    /// Tonight screen's content, once per launch.
    static func contentReady() {
        guard !reportedContent else { return }
        reportedContent = true
        afterNextFrame {
            guard let start = processStart() else { return }
            let ms = (Date().timeIntervalSince1970 - start) * 1000
            logger.notice("launch_to_content_ms=\(ms, format: .fixed(precision: 1), privacy: .public)")
        }
    }

    /// The first display-link tick precedes the commit of the frame holding
    /// the pending change; the second follows its presentation.
    private static func afterNextFrame(_ body: @escaping @MainActor () -> Void) {
        FrameWaiter(ticks: 2, body: body).start()
    }

    private static func processStart() -> TimeInterval? {
        var info = kinfo_proc()
        var size = MemoryLayout<kinfo_proc>.stride
        var mib: [Int32] = [CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid()]
        guard sysctl(&mib, u_int(mib.count), &info, &size, nil, 0) == 0 else { return nil }
        let start = info.kp_proc.p_un.__p_starttime
        return TimeInterval(start.tv_sec) + TimeInterval(start.tv_usec) / 1_000_000
    }
}

/// Runs a closure after a number of display-link ticks. The link retains
/// its target, which keeps the waiter alive until it invalidates.
@MainActor
private final class FrameWaiter {
    private var remaining: Int
    private let body: @MainActor () -> Void

    init(ticks: Int, body: @escaping @MainActor () -> Void) {
        remaining = ticks
        self.body = body
    }

    func start() {
        CADisplayLink(target: self, selector: #selector(tick)).add(to: .main, forMode: .common)
    }

    @objc private func tick(_ link: CADisplayLink) {
        remaining -= 1
        guard remaining <= 0 else { return }
        link.invalidate()
        body()
    }
}

/// One interval's frames. A frame is late when it lands more than half a
/// refresh after its slot; its hitch time is how far past the slot it lands.
private struct FrameStats {
    let start: CFTimeInterval
    var count = 0
    var late = 0
    var hitch: CFTimeInterval = 0
    var refresh: CFTimeInterval = 0

    mutating func add(delta: CFTimeInterval, refresh: CFTimeInterval) {
        count += 1
        self.refresh = refresh
        if delta > refresh * 1.5 {
            late += 1
            hitch += delta - refresh
        }
    }
}

/// Reports the time between display-link ticks and the refresh interval
/// the link is running at.
@MainActor
private final class FrameMonitor {
    private let onFrame: @MainActor (CFTimeInterval, CFTimeInterval) -> Void
    private var link: CADisplayLink?
    private var last: CFTimeInterval?

    init(onFrame: @escaping @MainActor (CFTimeInterval, CFTimeInterval) -> Void) {
        self.onFrame = onFrame
    }

    func start() {
        let link = CADisplayLink(target: self, selector: #selector(tick))
        // Watch at the panel's full rate, as the animations being watched run.
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
        link.add(to: .main, forMode: .common)
        self.link = link
    }

    func stop() {
        link?.invalidate()
        link = nil
    }

    @objc private func tick(_ link: CADisplayLink) {
        defer { last = link.timestamp }
        guard let last else { return }
        onFrame(link.timestamp - last, link.targetTimestamp - link.timestamp)
    }
}
