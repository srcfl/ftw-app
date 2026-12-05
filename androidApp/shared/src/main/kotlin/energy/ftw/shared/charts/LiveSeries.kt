package energy.ftw.shared.charts

import energy.ftw.shared.rounded
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * One live frame of a value: when it was stamped, the watts, and whether
 * this phone saw it live.
 */
public data class LiveSample(
    val t: Double,
    val v: Double,
    /**
     * False for a point kept from before this launch or filled in from
     * history: drawn in ink, never in phosphor.
     */
    val seen: Boolean = true,
) {
    public companion object {
        /**
         * Through FTW Cloud frames come as readings land, up to five a
         * second, and most carry another device's news. A value a trace
         * holds, read again within this, adds no point; a device that did
         * not move still repeats once a second, as at 1 Hz. The phone's ring
         * keeps the same rule (`LiveTrace.repeatMs` on iPhone).
         */
        public const val REPEAT_MS: Double = 1_000.0

        /**
         * Whether [next] adds a point after [last]: it is newer, and its
         * value or sight moved, or a second has passed.
         */
        public fun adds(next: LiveSample, last: LiveSample?): Boolean {
            if (last == null) return true
            if (!(next.t > last.t)) return false
            return next.v != last.v || next.seen != last.seen || next.t - last.t >= REPEAT_MS
        }
    }
}

/**
 * The live trace's geometry, built once per reading off the main thread.
 *
 * It draws one point per reading, not per frame: a slow device repeats its
 * value in every 1 Hz frame, and a frame that repeats is no new truth. The
 * readings pass through a Gaussian in screen space, 2.5 pt wide or most of
 * one read period for a slower device, whose reach shrinks to nothing at
 * the head, so the head is the raw last reading and the line never leaves
 * the range of the readings near it. A band shows the lowest and highest
 * raw reading of each 2 s frame on the clock, so it holds still as the
 * trace scrolls.
 *
 * A silence up to three of the device's own read periods is joined: a
 * device read every 5 s leaves 5 s between readings, and that is no gap.
 * Only a longer silence breaks the line. Points this phone did not see
 * live draw in ink.
 *
 * x is placed for [nowMs]: now sits [inset] inside the right edge. A view
 * scrolls by translating by [shift]; nothing rebuilds per frame.
 */
public data class LiveSeries(
    val nowMs: Double,
    val windowMs: Double,
    val size: CGSize,
    val inset: Double,
    val domain: YDomain,
    /** How often the device itself reads, as its readings show. */
    val periodMs: Double,
    /** The longest silence the line joins. */
    val gapMs: Double,
    /** Each run's readings, oldest first: one per reading. The scrub's dot sits on these. */
    val runs: List<List<LiveSample>>,
    /**
     * Each run smoothed and thinned, in time and watts, so a slide can
     * blend one geometry into the next by reading time.
     */
    val curves: List<List<Point>>,
    /** The lowest and highest raw reading per 2 s frame, per run. */
    val frames: List<List<Frame>>,
    /** The silences, oldest first, the quiet head last. */
    val gaps: List<Gap>,
    /** The smoothed line where this phone saw it live, and where it did not. */
    val line: ChartPath,
    val lineUnseen: ChartPath,
    /** The same curves closed on zero. */
    val body: ChartPath,
    val bodyUnseen: ChartPath,
    /** One shape per run. */
    val band: ChartPath,
    /** The last raw reading, where the head sits. */
    val head: CGPoint?,
    val last: LiveSample?,
    /**
     * Every reading in the window is at rest: the chart draws the dotted
     * baseline mid-plot, as Now draws a node at rest, and no line.
     */
    val atRest: Boolean = false,
) {
    /** A smoothed point, in time and watts. */
    public data class Point(val t: Double, val v: Double, val seen: Boolean)

    /**
     * A silence that breaks the line, from the last reading before it to
     * the first after it, or to now when the stream is quiet.
     */
    public data class Gap(val fromMs: Double, val toMs: Double)

    /**
     * One 2 s frame of the band: where it starts on the clock and the
     * lowest and highest reading in it.
     */
    public data class Frame(val startMs: Double, val low: Double, val high: Double)

    /** The line and the body of some curves, split by sight. */
    public data class Paths(val line: ChartPath, val lineUnseen: ChartPath, val body: ChartPath, val bodyUnseen: ChartPath)

    /** Points per ms across the plot. */
    public val ptPerMs: Double get() = if (windowMs > 0) (size.width - inset) / windowMs else 0.0

    /** Where a moment sits, for the geometry's own now. */
    public fun x(t: Double): Double = size.width - inset - (nowMs - t) * ptPerMs

    /** How far the drawing has moved left by [ms]. */
    public fun shift(ms: Double): Double = (ms - nowMs) * ptPerMs

    public val map: YMap get() = YMap(domain, size.height)

    /** Every reading, oldest first, for one binary search under a finger. */
    public val readings: List<LiveSample> get() = runs.flatten()

    /**
     * Where an observed curve can cover a stored mean. A lone reading is a
     * point, not a stretch, and a source silence covers nothing.
     */
    public val observedRanges: List<ClosedFloatingPointRange<Double>>
        get() = runs.mapNotNull { run ->
            val first = run.firstOrNull()
            val last = run.lastOrNull()
            if (run.size > 1 && first != null && last != null && last.t > first.t) first.t..last.t else null
        }

    /** The whole line, seen or not, for tests and the calm metrics. */
    public val wholeLine: ChartPath
        get() = ChartPath.build {
            for (curve in curves) addMonotone(curve.map { CGPoint(x(it.t), map.y(it.v)) })
        }

    /**
     * The last run part way from [old] to this, [progress] from 0 to 1, in
     * this geometry's points. Each point the two share by reading time
     * moves from its old value to its new one; the head travels the segment
     * from the old head to the new one. Every value drawn lies between two
     * values the readings gave, so the slide shows nothing the box did not
     * send. Null when there is nothing to blend: no old run, a new run, or
     * another domain.
     */
    public fun sliding(old: LiveSeries, progress: Double): List<Point>? {
        if (!(progress < 1) || old.domain != domain) return null
        val newRun = curves.lastOrNull() ?: return null
        val oldRun = old.curves.lastOrNull() ?: return null
        val oldHead = oldRun.lastOrNull() ?: return null
        val newHead = newRun.lastOrNull() ?: return null
        if (!(newHead.t > oldHead.t)) return null
        val first = newRun.firstOrNull() ?: return null
        if (!(first.t <= oldHead.t)) return null
        val p = min(max(progress, 0.0), 1.0)
        val before = HashMap<Double, Double>(oldRun.size * 2)
        for (q in oldRun) before[q.t + 0.0] = q.v
        val headT = oldHead.t + (newHead.t - oldHead.t) * p
        val out = ArrayList<Point>(newRun.size)
        for (q in newRun) {
            if (!(q.t <= oldHead.t)) continue
            val v = before[q.t + 0.0]?.let { it + (q.v - it) * p } ?: q.v
            out.add(Point(q.t, v, q.seen))
        }
        // The head on its way along the segment between two readings.
        if (headT > (out.lastOrNull()?.t ?: Double.NEGATIVE_INFINITY)) {
            out.add(Point(headT, oldHead.v + (newHead.v - oldHead.v) * p, newHead.seen))
        }
        return out
    }

    /**
     * This series as its slide from [old] draws it at [progress]: the last
     * run where the slide has it now. A reading that lands mid-slide slides
     * on from here, instead of jumping to where the last slide was headed.
     */
    public fun midSlide(old: LiveSeries, progress: Double): LiveSeries {
        val curve = sliding(old, progress) ?: return this
        if (curves.isEmpty()) return this
        return copy(curves = curves.dropLast(1) + listOf(curve))
    }

    /** A curve as line and body paths in this geometry, for one frame of a slide: the same split by sight as a built run. */
    public fun paths(curve: List<Point>): Paths {
        val sink = Sink()
        sink.addCurve(this, curve)
        return sink.paths()
    }

    /** The runs before the last, as built: a slide redraws only the last. */
    public fun pathsBeforeLast(): Paths {
        val sink = Sink()
        for (curve in curves.dropLast(1)) sink.addCurve(this, curve)
        return sink.paths()
    }

    /** Where the line and the body are built, split by sight. */
    private class Sink {
        val line = ChartPath.Builder()
        val lineUnseen = ChartPath.Builder()
        val body = ChartPath.Builder()
        val bodyUnseen = ChartPath.Builder()

        fun paths(): Paths = Paths(line.build(), lineUnseen.build(), body.build(), bodyUnseen.build())

        /**
         * One run's curve into the line and body paths, split where this
         * phone's view changes between live and not. The curve is one
         * Steffen cubic over the whole run, so the colour changes and the
         * shape does not.
         */
        fun addCurve(g: LiveSeries, curve: List<Point>) {
            val map = g.map
            val pts = curve.map { CGPoint(g.x(it.t), map.y(it.v)) }
            if (pts.isEmpty()) return
            val whole = ChartPaths.monotone(pts).elements
            if (pts.size <= 1) {
                if (curve[0].seen) line.addAll(whole) else lineUnseen.addAll(whole)
                return
            }
            val base = map.baseline
            var groupStart = 0
            var groupSeen = curve[0].seen && curve[1].seen
            fun close(end: Int) {
                val l = ArrayList<ChartPath.Element>()
                l.add(ChartPath.Element.Move(pts[groupStart]))
                l.addAll(whole.subList(groupStart + 1, end + 1))
                val b = ArrayList(l)
                b.add(ChartPath.Element.Line(CGPoint(pts[end].x, base)))
                b.add(ChartPath.Element.Line(CGPoint(pts[groupStart].x, base)))
                b.add(ChartPath.Element.Close)
                if (groupSeen) {
                    line.addAll(l)
                    body.addAll(b)
                } else {
                    lineUnseen.addAll(l)
                    bodyUnseen.addAll(b)
                }
            }
            for (k in 1 until pts.size) {
                val seen = curve[k - 1].seen && curve[k].seen
                if (seen != groupSeen) {
                    close(k - 1)
                    groupStart = k - 1
                    groupSeen = seen
                }
            }
            close(pts.size - 1)
        }
    }

    public companion object {
        public const val SIGMA: Double = 2.5
        public const val HEAD_INSET: Double = 6.0
        public const val BAND_FRAME_MS: Double = 2_000.0

        /** After smoothing, one drawn point per this many points of width. */
        public const val STEP: Double = 1.5

        /** A silence up to this many read periods is joined. */
        public const val JOIN_PERIODS: Double = 3.0

        /** The Gaussian is at least this many read periods wide. */
        public const val PERIOD_REACH: Double = 1.0

        /**
         * The trace of [frames] (sorted by time) in a window [windowMs] long
         * that ends at [nowMs], on a plot of [size]. [sourceGapMs] is the
         * longest silence the way the frames came by allows (3.5 s on the
         * box's own session); the device's own read period, from its readings unless
         * [periodMs] is given, can only lengthen it. [previous] is the domain
         * on screen, so the axis holds still; [floor] is the node's least
         * scale. With [restW], the scale comes from the window alone
         * ([domain]) and [floor] is not used.
         */
        public fun build(
            frames: List<LiveSample>,
            sourceGapMs: Double,
            periodMs: Double? = null,
            windowMs: Double,
            nowMs: Double,
            size: CGSize,
            previous: YDomain? = null,
            floor: Double = 1.0,
            restW: Double? = null,
            sigma: Double = SIGMA,
            inset: Double = HEAD_INSET,
        ): LiveSeries {
            // Keep the reading before the window too, so the line runs off
            // the left edge instead of starting inside it.
            val fromMs = nowMs - windowMs
            val firstInside = frames.indexOfFirst { it.t >= fromMs }.let { if (it < 0) frames.size else it }
            val kept = frames.subList(max(0, firstInside - 1), frames.size).takeWhile { it.t <= nowMs }
            val period = periodMs ?: period(kept) ?: 1_000.0
            val gap = max(sourceGapMs, JOIN_PERIODS * period)
            val runs = readings(kept, periodMs = period, gapMs = gap)
            val frameBands = runs.map { bandFrames(it, frameMs = BAND_FRAME_MS) }

            var low = 0.0
            var high = 0.0
            for (run in frameBands) {
                for (f in run) {
                    low = min(low, f.low)
                    high = max(high, f.high)
                }
            }
            val dom = restW?.let { domain(low = low, high = high, restW = it, previous = previous) }
                ?: YDomain.stable(low = low, high = high, previous = previous, floor = floor)
            var series = LiveSeries(
                nowMs = nowMs, windowMs = windowMs, size = size, inset = inset, domain = dom, periodMs = period, gapMs = gap,
                runs = runs, curves = emptyList(), frames = frameBands, gaps = emptyList(),
                line = ChartPath(), lineUnseen = ChartPath(), body = ChartPath(), bodyUnseen = ChartPath(), band = ChartPath(),
                head = null, last = runs.lastOrNull()?.lastOrNull(),
            )
            if (restW != null && runs.isNotEmpty()) series = series.copy(atRest = high <= restW && low >= -restW)
            val pt = series.ptPerMs
            // 2.5 pt is about 2 s: enough to calm a 1 Hz meter. A slower
            // device leaves its readings further apart than that, so the
            // Gaussian widens to most of one read period and still reaches
            // its neighbours; the band keeps the peaks it cuts.
            val sigmaMs = if (pt > 0) max(sigma / pt, PERIOD_REACH * period) else 0.0
            val stepMs = if (pt > 0) STEP / pt else 0.0

            val curves = ArrayList<List<Point>>()
            val sink = Sink()
            val band = ChartPath.Builder()
            val map = series.map
            for ((run, fs) in runs.zip(frameBands)) {
                // On a long window the Gaussian spans minutes: readings that
                // close together are averaged into bins a quarter of it wide
                // first, so smoothing stays linear in the readings.
                val bins = binned(run, widthMs = sigmaMs / 4, periodMs = period)
                val curve = thinned(smoothed(bins.samples, sigmaMs = sigmaMs, weights = bins.weights), stepMs = stepMs)
                curves.add(curve)
                sink.addCurve(series, curve)
                // One run's band: a frame's point sits at its middle on the
                // clock, kept inside the run, so the band never reaches past
                // the head.
                val first = run.firstOrNull()?.t
                val lastT = run.lastOrNull()?.t
                if (first != null && lastT != null) {
                    val xs = fs.map { series.x(min(max(it.startMs + BAND_FRAME_MS / 2, first), lastT)) }
                    band.addBand(
                        highs = xs.zip(fs) { x, f -> CGPoint(x, map.y(f.high)) },
                        lows = xs.zip(fs) { x, f -> CGPoint(x, map.y(f.low)) },
                    )
                }
            }
            val gaps = ArrayList<Gap>()
            for ((a, b) in runs.zip(runs.drop(1))) {
                val end = a.lastOrNull()
                val start = b.firstOrNull()
                if (end != null && start != null) gaps.add(Gap(fromMs = end.t, toMs = start.t))
            }
            var head: CGPoint? = null
            val last = series.last
            if (last != null) {
                if (nowMs - last.t > gap) gaps.add(Gap(fromMs = last.t, toMs = nowMs))
                head = CGPoint(series.x(last.t), map.y(last.v))
            }
            val drawn = sink.paths()
            return series.copy(
                curves = curves, gaps = gaps, line = drawn.line, lineUnseen = drawn.lineUnseen, body = drawn.body, bodyUnseen = drawn.bodyUnseen,
                band = band.build(), head = head,
            )
        }

        /**
         * The live scale, from the window's own readings: each side ends on
         * nice(1.1 × its peak), and a side is there only when the window
         * goes past rest that way, so a window of one sign keeps zero at the
         * edge and a 450 W battery fills most of the plot. A window at rest
         * has no peak to fit: zero sits mid-plot, on the least scale either
         * side. The scale holds still as [YDomain.stable] does, except that
         * the rest scale is never held.
         */
        public fun domain(low: Double, high: Double, restW: Double, previous: YDomain?): YDomain {
            val rest = restDomain(restW)
            val up = if (high > restW) high else 0.0
            val down = if (low < -restW) low else 0.0
            if (!(up > 0 || down < 0)) return rest
            return YDomain.stable(low = down, high = up, previous = if (previous == rest) null else previous, floor = max(restW, 1.0))
        }

        /** Zero mid-plot, on the least scale a side may have. */
        public fun restDomain(restW: Double): YDomain {
            val r = YDomain.nice(max(restW, 1.0) * 1.1)
            return YDomain(lower = -r, upper = r)
        }

        /**
         * The device's read period, from how often its value changes. A
         * reading that repeats the last one only lengthens the time to the
         * next change, never shortens it, so the period is near the short
         * end: the fifth of the times between one new value and the next.
         * Null when it changed too seldom to tell.
         */
        public fun period(frames: List<LiveSample>): Double? {
            val changes = ArrayList<Double>()
            var last: LiveSample? = null
            var lastChange: Double? = null
            for (f in frames) {
                val l = last
                last = f
                if (l == null || f.v == l.v) continue
                lastChange?.let { changes.add(f.t - it) }
                lastChange = f.t
            }
            if (changes.size < 3) return null
            val short = changes.sorted()[changes.size / 5]
            return min(max((short / 1_000).rounded() * 1_000, 1_000.0), 120_000.0)
        }

        /**
         * Frames to readings, split into runs at each silence longer than
         * [gapMs]. A run of equal frames is one reading at its first frame.
         * If it lasts longer than 1.5 read periods it also keeps a point one
         * period before the next value, so a steady value draws flat and
         * only the last period slopes. A run's last frame stays, so the line
         * holds its value up to the silence or the head.
         */
        public fun readings(frames: List<LiveSample>, periodMs: Double, gapMs: Double): List<List<LiveSample>> {
            val runs = ArrayList<List<LiveSample>>()
            var run = ArrayList<LiveSample>()
            var i = 0
            while (i < frames.size) {
                // The equal frames that start at i, inside one run, seen alike.
                var j = i
                while (j + 1 < frames.size && frames[j + 1].v == frames[i].v && frames[j + 1].seen == frames[i].seen && frames[j + 1].t - frames[j].t <= gapMs) j += 1
                val first = frames[i]
                val lastEqual = frames[j]
                run.add(first)
                val next = if (j + 1 < frames.size) frames[j + 1] else null
                if (next != null && next.t - lastEqual.t <= gapMs) {
                    // The value changes inside the run.
                    val held = next.t - periodMs
                    if (next.t - first.t > 1.5 * periodMs && held > first.t) run.add(LiveSample(held, first.v, first.seen))
                } else {
                    // A silence or the head: the run ends on its last frame.
                    if (lastEqual.t > first.t) run.add(lastEqual)
                    runs.add(run)
                    run = ArrayList()
                }
                i = j + 1
            }
            return runs
        }

        /** Readings averaged into bins, each with how many readings it holds. */
        public data class Binned(val samples: List<LiveSample>, val weights: List<Double>?)

        /**
         * Readings averaged into bins [widthMs] wide, on buckets of the clock
         * so the same readings make the same bins from one build to the
         * next. The first and the last reading stay as they are, so the line
         * still starts at its first reading and ends at the head. A bin is
         * seen only if every reading in it was. Bins no wider than two read
         * periods change nothing, and the run comes back as it was. Each
         * bin's weight is how many readings it holds, so smoothing the bins
         * weighs them as it would weigh the readings.
         */
        public fun binned(run: List<LiveSample>, widthMs: Double, periodMs: Double): Binned {
            if (!(run.size > 3 && widthMs.isFinite() && widthMs > 2 * periodMs)) return Binned(run, null)
            val out = ArrayList<LiveSample>()
            out.add(run[0])
            val weights = ArrayList<Double>()
            weights.add(1.0)
            var bucket = Double.NaN
            var st = 0.0
            var sv = 0.0
            var n = 0.0
            var seen = true
            fun flush() {
                if (!(n > 0)) return
                out.add(LiveSample(st / n, sv / n, seen))
                weights.add(n)
            }
            for (q in run.subList(1, run.size - 1)) {
                val b = floor(q.t / widthMs)
                if (b != bucket) {
                    flush()
                    bucket = b
                    st = 0.0
                    sv = 0.0
                    n = 0.0
                    seen = true
                }
                st += q.t
                sv += q.v
                n += 1
                seen = seen && q.seen
            }
            flush()
            out.add(run[run.size - 1])
            weights.add(1.0)
            return Binned(out, weights)
        }

        /**
         * Zero-phase Gaussian over one run, [sigmaMs] wide in time (2.5 pt of
         * width). The reach shrinks to nothing at the head, so the last
         * reading is drawn raw. It weights real readings only, so it stays
         * inside their range. [weights], one per reading, weigh a bin of
         * readings as the readings.
         */
        public fun smoothed(run: List<LiveSample>, sigmaMs: Double, weights: List<Double>? = null): List<Point> {
            val out = run.map { Point(it.t, it.v, it.seen) }.toMutableList()
            if (!(run.size > 2 && sigmaMs > 0)) return out
            val head = run.last().t
            for (i in run.indices) {
                val reach = min(3 * sigmaMs, head - run[i].t)
                if (!(reach > 0)) continue
                var sw = 0.0
                var sv = 0.0
                var j = i
                while (j >= 0 && run[i].t - run[j].t <= reach) {
                    val d = (run[j].t - run[i].t) / sigmaMs
                    val w = exp(-0.5 * d * d) * (weights?.get(j) ?: 1.0)
                    sw += w
                    sv += w * run[j].v
                    j -= 1
                }
                j = i + 1
                while (j < run.size && run[j].t - run[i].t <= reach) {
                    val d = (run[j].t - run[i].t) / sigmaMs
                    val w = exp(-0.5 * d * d) * (weights?.get(j) ?: 1.0)
                    sw += w
                    sv += w * run[j].v
                    j += 1
                }
                out[i] = out[i].copy(v = sv / sw)
            }
            return out
        }

        /**
         * At most one point per [stepMs], on buckets of the clock so the
         * same readings stay from one build to the next; the first and the
         * last point always stay.
         */
        public fun thinned(p: List<Point>, stepMs: Double): List<Point> {
            if (!(p.size > 2 && stepMs > 0)) return p
            val out = ArrayList<Point>(p.size)
            out.add(p[0])
            var bucket = floor(p[0].t / stepMs)
            for (q in p.subList(1, p.size - 1)) {
                val b = floor(q.t / stepMs)
                if (b == bucket) continue
                bucket = b
                out.add(q)
            }
            val last = p[p.size - 1]
            if (out.size > 1 && last.t - out[out.size - 1].t < stepMs / 2) out.removeAt(out.size - 1)
            out.add(last)
            return out
        }

        /**
         * The readings of one run in frames [frameMs] long that start on the
         * clock (a multiple of [frameMs] since 1970), never at the window's
         * edge, so a frame holds the same readings however the window moves.
         */
        public fun bandFrames(run: List<LiveSample>, frameMs: Double): List<Frame> {
            val out = ArrayList<Frame>()
            for (s in run) {
                val start = floor(s.t / frameMs) * frameMs
                val last = out.lastOrNull()
                if (last != null && last.startMs == start) {
                    out[out.size - 1] = last.copy(low = min(last.low, s.v), high = max(last.high, s.v))
                } else {
                    out.add(Frame(start, s.v, s.v))
                }
            }
            return out
        }
    }
}
