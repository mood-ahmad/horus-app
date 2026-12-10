package neth.iecal.curbox.ui.fragments.main.reducers.analytics

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.color.MaterialColors
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.FragmentAdvancedAnalyticsBinding
import neth.iecal.curbox.databinding.ItemAnalyticsPartRowBinding
import neth.iecal.curbox.databinding.ItemAnalyticsRowBinding
import neth.iecal.curbox.databinding.ViewAnalyticsHeroBinding
import neth.iecal.curbox.ui.views.ShareBarView
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import neth.iecal.curbox.ui.motion.HorusMotion
import neth.iecal.curbox.ui.views.ScreenFade

/**
 * A detailed look at how time is spent: daily and hourly patterns, a weekday by hour heatmap,
 * app categories, every app, websites, short videos, focus sessions and mindful pauses.
 *
 * Each tab leads with one figure and at most three figures beside it, so the numbers that matter
 * read first. A section whose every value is zero collapses to a single line instead of a grid of
 * zeroes, and a duration under a minute is said once, at the top of the tab, never again per row.
 */
class AdvancedAnalyticsFragment : Fragment() {

    private var _binding: FragmentAdvancedAnalyticsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: AdvancedAnalyticsViewModel by viewModels()

    private var showAllApps = false

    /** Set once the tab's first under a minute duration has been written, so it is said once. */
    private var saidUnderMinute = false

    private val appLocale: Locale
        get() = resources.configuration.locales[0]

    private val shortDayFormat by lazy { DateTimeFormatter.ofPattern("d MMM", appLocale) }
    private val fullDayFormat by lazy { DateTimeFormatter.ofPattern("d MMMM", appLocale) }

    private val rangeChips by lazy {
        mapOf(
            R.id.chip_7_days to 7,
            R.id.chip_14_days to 14,
            R.id.chip_30_days to 30,
            R.id.chip_90_days to 90
        )
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAdvancedAnalyticsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Top only. The bottom edge of this screen runs through the cards, and the fade paints the
        // surface colour, so over a card it reads as a black band across it instead of a dissolve.
        ScreenFade.top(view)
        binding.toolbar.setNavigationOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }

        setupTabs()
        setupCollapsibles()

        rangeChips.entries.firstOrNull { it.value == viewModel.rangeDays }?.let {
            binding.chipGroupRange.check(it.key)
        }
        binding.chipGroupRange.setOnCheckedStateChangeListener { _, checkedIds ->
            val days = checkedIds.firstOrNull()?.let { rangeChips[it] } ?: return@setOnCheckedStateChangeListener
            viewModel.load(days)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state -> render(state) }
            }
        }
        viewModel.load()
    }

    private fun render(state: AdvancedAnalyticsViewModel.State) {
        when (state) {
            AdvancedAnalyticsViewModel.State.Loading -> {
                binding.progressLoading.isVisible = true
                binding.analyticsContent.isVisible = false
                binding.emptyView.isVisible = false
            }
            is AdvancedAnalyticsViewModel.State.Ready -> {
                val report = state.report
                binding.progressLoading.isVisible = false
                binding.textRange.text = getString(
                    R.string.analytics_range_label,
                    report.start.format(fullDayFormat),
                    report.end.format(fullDayFormat)
                )
                binding.emptyView.isVisible = !report.hasUsage
                binding.analyticsContent.isVisible = report.hasUsage
                if (report.hasUsage) {
                    bindReport(report)
                    binding.analyticsContent.alpha = 0f
                    binding.analyticsContent.animate().alpha(1f).setDuration(HorusMotion.BASE)
                        .setInterpolator(HorusMotion.standard).start()
                }
            }
        }
    }

    private fun bindReport(report: AdvancedAnalyticsReport) {
        bindOverview(report)
        bindDays(report)
        bindTimes(report)
        bindApps(report)
        bindFocus(report)
        bindReels(report)
    }

    // ---- Overview ---------------------------------------------------------------------------

    private fun bindOverview(report: AdvancedAnalyticsReport) {
        resetDurationGuard()
        val opensPerDay = if (report.dayCount == 0) 0 else report.launches / report.dayCount

        val changeLine = if (report.previousTotalTime > 0L) {
            val percent = ((report.totalTime - report.previousTotalTime) * 100f / report.previousTotalTime).roundToInt()
            val percentText = getString(R.string.analytics_percent, abs(percent))
            joinDetails(
                getString(if (percent >= 0) R.string.analytics_change_up else R.string.analytics_change_down, percentText),
                getString(R.string.analytics_change_detail, report.dayCount)
            )
        } else {
            getString(R.string.analytics_change_none)
        }

        bindHero(
            binding.heroOverview,
            value = shortDuration(report.totalTime),
            label = getString(R.string.analytics_total_time),
            caption = changeLine,
            figures = listOf(
                Tile(
                    preciseDuration(report.dailyAverage),
                    getString(R.string.analytics_daily_average),
                    isZero = report.dailyAverage <= 0L
                ),
                Tile(
                    report.launches.toString(),
                    getString(R.string.analytics_app_opens),
                    getString(R.string.analytics_per_day, opensPerDay.toString()),
                    isZero = report.launches == 0
                ),
                Tile(
                    report.appsUsed.toString(),
                    getString(R.string.analytics_apps_used),
                    isZero = report.appsUsed == 0
                )
            )
        )

        binding.containerOverviewDetails.removeAllViews()
        addRow(
            binding.containerOverviewDetails,
            getString(R.string.analytics_active_days),
            getString(R.string.analytics_days_of, report.activeDays, report.dayCount)
        )
        addRow(
            binding.containerOverviewDetails,
            getString(R.string.analytics_average_visit),
            preciseDuration(report.averageSession)
        )
        addRow(
            binding.containerOverviewDetails,
            getString(R.string.analytics_peak_hour),
            hourLabel(report.peakHour)
        )
        addRow(
            binding.containerOverviewDetails,
            getString(R.string.analytics_weekday_average),
            preciseDuration(report.weekdayAverage)
        )
        addRow(
            binding.containerOverviewDetails,
            getString(R.string.analytics_weekend_average),
            preciseDuration(report.weekendAverage)
        )

        // The paragraph that used to sit under the tiles: its facts are in the figures above, the
        // sentences behind the disclosure.
        val dayShare = (report.dailyAverage * 100f / DAY_MS).roundToInt()
        val lines = mutableListOf(
            getString(R.string.analytics_summary_total, formatDurationLong(report.totalTime), formatDurationLong(report.dailyAverage), dayShare)
        )
        if (report.apps.size > 3) {
            lines += getString(R.string.analytics_summary_top_three, (report.topThreeShare * 100).roundToInt())
        }
        if (report.peakHour >= 0) lines += getString(R.string.analytics_summary_peak, hourLabel(report.peakHour))
        val weekendGap = report.weekendAverage - report.weekdayAverage
        if (report.weekendAverage > 0L && report.weekdayAverage > 0L && abs(weekendGap) >= 60_000L) {
            lines += getString(
                if (weekendGap > 0) R.string.analytics_summary_weekend_more else R.string.analytics_summary_weekend_less,
                preciseDuration(abs(weekendGap))
            )
        }
        if (report.partsOfDay[0] >= 60_000L) {
            lines += getString(R.string.analytics_summary_night, preciseDuration(report.partsOfDay[0]))
        }
        binding.textSummary.text = lines.joinToString("\n\n")
    }

    private fun bindDays(report: AdvancedAnalyticsReport) {
        val totals = report.dailyTotals
        val (labelFormat, labelEvery) = when {
            totals.size <= 7 -> weekdayFormat to 1
            totals.size <= 14 -> dayNumberFormat to 1
            totals.size <= 30 -> shortDayFormat to 7
            else -> shortDayFormat to 15
        }
        binding.textDaysHint.text = getString(R.string.analytics_days_hint)
        binding.chartDays.setData(
            values = totals.map { it.totalTime.toFloat() },
            labels = totals.map { it.date.format(labelFormat) },
            labelEvery = labelEvery,
            selected = totals.lastIndex,
            average = report.dailyAverage.toFloat(),
            averageText = getString(R.string.analytics_chart_average) + " " + preciseDuration(report.dailyAverage),
            emphasis = totals.lastIndex,
            legend = periodLabel(),
            axisFormat = ::axisFormatter
        )
        fun showDay(index: Int) {
            val day = totals.getOrNull(index) ?: return
            binding.textDaysSelected.text = getString(
                R.string.analytics_day_selected, day.date.format(fullDayFormat), preciseDuration(day.totalTime)
            )
        }
        binding.chartDays.setOnBarSelectedListener(::showDay)
        showDay(totals.lastIndex)

        binding.containerDays.removeAllViews()
        report.busiestDay?.let {
            addRow(binding.containerDays, getString(R.string.analytics_busiest_day), preciseDuration(it.totalTime),
                detail = it.date.format(fullDayFormat))
        }
        report.quietestDay?.let {
            addRow(binding.containerDays, getString(R.string.analytics_quietest_day), preciseDuration(it.totalTime),
                detail = it.date.format(fullDayFormat))
        }
        val maxAverage = maxOf(report.weekdayAverage, report.weekendAverage).coerceAtLeast(1L)
        addRow(binding.containerDays, getString(R.string.analytics_weekday_average), preciseDuration(report.weekdayAverage),
            progress = report.weekdayAverage.toFloat() / maxAverage)
        addRow(binding.containerDays, getString(R.string.analytics_weekend_average), preciseDuration(report.weekendAverage),
            progress = report.weekendAverage.toFloat() / maxAverage)
    }

    // ---- Times ------------------------------------------------------------------------------

    private fun bindTimes(report: AdvancedAnalyticsReport) {
        resetDurationGuard()
        val peak = report.peakHour
        val peakTime = if (peak >= 0) report.hourly[peak] else 0L
        bindHero(
            binding.heroTimes,
            value = shortDuration(peakTime),
            label = joinDetails(
                getString(R.string.analytics_peak_hour),
                if (peak >= 0) hourLabel(peak) else null
            ),
            caption = null,
            figures = listOf(
                Tile(
                    preciseDuration(report.totalTime),
                    getString(R.string.analytics_total_time),
                    isZero = report.totalTime <= 0L
                ),
                Tile(
                    preciseDuration(report.dailyAverage),
                    getString(R.string.analytics_daily_average),
                    isZero = report.dailyAverage <= 0L
                )
            )
        )
        bindHours(report)
        bindWeek(report)
    }

    private fun bindHours(report: AdvancedAnalyticsReport) {
        binding.textHoursHint.text = getString(R.string.analytics_hours_hint)
        val initial = if (report.peakHour >= 0) report.peakHour else LocalTime.now().hour
        binding.chartHours.setData(
            values = report.hourly.map { it.toFloat() },
            labels = (0 until 24).map { hourLabel(it) },
            labelEvery = 6,
            selected = initial,
            average = if (report.hourly.isEmpty()) 0f else report.hourly.average().toFloat(),
            averageText = getString(R.string.analytics_chart_average) + " " +
                preciseDuration(if (report.hourly.isEmpty()) 0L else report.hourly.average().toLong()),
            emphasis = LocalTime.now().hour,
            legend = getString(R.string.analytics_section_hours),
            axisFormat = ::axisFormatter
        )
        fun showHour(hour: Int) {
            val total = report.hourly[hour]
            binding.textHoursSelected.text = getString(
                R.string.analytics_hour_selected,
                hourLabel(hour),
                preciseDuration(total),
                preciseDuration(total / report.dayCount.coerceAtLeast(1))
            )
        }
        binding.chartHours.setOnBarSelectedListener(::showHour)
        showHour(initial)

        val partLabels = listOf(
            R.string.analytics_part_night,
            R.string.analytics_part_morning,
            R.string.analytics_part_afternoon,
            R.string.analytics_part_evening
        )
        binding.containerPartsOfDay.removeAllViews()
        val emptyParts = mutableListOf<String>()
        report.partsOfDay.forEachIndexed { index, time ->
            if (time <= 0L) {
                emptyParts += shortPartLabel(getString(partLabels[index]))
                return@forEachIndexed
            }
            addPartRow(
                binding.containerPartsOfDay,
                getString(partLabels[index]),
                preciseDuration(time),
                getString(R.string.analytics_percent, percentOf(time, report.totalTime))
            )
        }
        // Four rows that all say 0% are one fact, so they become one line.
        binding.textPartsZero.isVisible = emptyParts.isNotEmpty()
        if (emptyParts.isNotEmpty()) {
            binding.textPartsZero.text = getString(
                R.string.analytics_parts_zero,
                emptyParts.joinToString(getString(R.string.analytics_detail_separator))
            )
        }
    }

    private fun bindWeek(report: AdvancedAnalyticsReport) {
        binding.textWeekHint.text = getString(R.string.analytics_week_hint)
        val locale = Locale.getDefault()
        val days = DayOfWeek.values().toList()
        binding.heatmapWeek.setData(
            report.weekHeatmap,
            days.map { it.getDisplayName(TextStyle.SHORT, locale) },
            listOf(0, 6, 12, 18).associateWith { hourLabel(it) }
        )
        fun showCell(row: Int, column: Int) {
            binding.textWeekSelected.text = getString(
                R.string.analytics_week_selected,
                days[row].getDisplayName(TextStyle.FULL, locale),
                hourLabel(column),
                preciseDuration(report.weekHeatmap[row][column])
            )
        }
        binding.heatmapWeek.setOnCellSelectedListener(::showCell)
        var busiest = 0 to 0
        report.weekHeatmap.forEachIndexed { row, values ->
            values.forEachIndexed { column, value ->
                if (value > report.weekHeatmap[busiest.first][busiest.second]) busiest = row to column
            }
        }
        showCell(busiest.first, busiest.second)
    }

    // ---- Apps -------------------------------------------------------------------------------

    private fun bindApps(report: AdvancedAnalyticsReport) {
        resetDurationGuard()
        val top = report.apps.firstOrNull()
        bindHero(
            binding.heroApps,
            value = if (top != null) shortDuration(top.totalTime) else getString(R.string.analytics_none),
            label = getString(R.string.analytics_top_app),
            caption = top?.let {
                joinDetails(
                    viewModel.appInfo(it.packageName).label.toString(),
                    getString(R.string.analytics_share_of_time, (it.share * 100).roundToInt())
                )
            },
            figures = listOf(
                Tile(report.appsUsed.toString(), getString(R.string.analytics_apps_used), isZero = report.appsUsed == 0),
                Tile(
                    report.categories.size.toString(),
                    getString(R.string.analytics_section_categories),
                    isZero = report.categories.isEmpty()
                ),
                Tile(
                    report.reelCount.toString(),
                    getString(R.string.analytics_reels_watched),
                    isZero = report.reelCount == 0
                )
            )
        )
        bindAppList(report)
        bindCategories(report)
        bindWebsites(report)
    }

    private fun bindAppList(report: AdvancedAnalyticsReport) {
        fun populate() {
            binding.containerApps.removeAllViews()
            binding.textAppsSelected.isVisible = false
            binding.textAppsSelected.text = null
            val visible = if (showAllApps) report.apps else report.apps.take(APPS_PREVIEW_COUNT)
            val colors = shareColors()
            bindShareBar(binding.barApps, report.apps.map { it.totalTime }, colors, report.apps.size)
            visible.forEachIndexed { index, app ->
                val info = viewModel.appInfo(app.packageName)
                val perDay = app.totalTime / report.dayCount.coerceAtLeast(1)
                // One compact line on the row. The rest waits behind a tap, like the chart readouts.
                val compact = joinDetails(
                    getString(R.string.analytics_share_of_time, (app.share * 100).roundToInt()),
                    getString(R.string.analytics_per_day, preciseDuration(perDay))
                )
                val trend = when {
                    app.previousTime <= 0L -> getString(R.string.analytics_trend_new)
                    app.totalTime >= app.previousTime ->
                        getString(R.string.analytics_trend_up, preciseDuration(app.totalTime - app.previousTime))
                    else -> getString(R.string.analytics_trend_down, preciseDuration(app.previousTime - app.totalTime))
                }
                val readout = listOf(
                    joinDetails(
                        getString(R.string.analytics_share_of_time, (app.share * 100).roundToInt()),
                        getString(R.string.analytics_per_day, preciseDuration(perDay)),
                        getString(R.string.analytics_used_on_days, app.daysUsed, report.dayCount)
                    ),
                    joinDetails(
                        resources.getQuantityString(R.plurals.analytics_opens, app.launches, app.launches),
                        if (app.launches > 0) getString(R.string.analytics_each_visit, preciseDuration(app.totalTime / app.launches)) else null,
                        if (app.peakHour >= 0) getString(R.string.analytics_busiest_around, hourLabel(app.peakHour)) else null
                    ),
                    joinDetails(
                        app.longestDay?.let {
                            getString(R.string.analytics_longest_day, it.date.format(shortDayFormat), preciseDuration(it.totalTime))
                        },
                        trend
                    )
                ).joinToString("\n")
                val rowView = addRow(
                    binding.containerApps,
                    info.label,
                    preciseDuration(app.totalTime),
                    progress = null,
                    detail = compact,
                    icon = info.icon ?: requireContext().getDrawable(R.drawable.logo),
                    detailSingleLine = true,
                    dotColor = shareDot(colors, index)
                )
                rowView.setOnClickListener {
                    binding.textAppsSelected.text = readout
                    binding.textAppsSelected.isVisible = true
                }
            }
            binding.btnShowAllApps.isVisible = report.apps.size > APPS_PREVIEW_COUNT
            binding.btnShowAllApps.setText(if (showAllApps) R.string.analytics_show_fewer_apps else R.string.analytics_show_all_apps)
        }
        binding.btnShowAllApps.setOnClickListener {
            showAllApps = !showAllApps
            populate()
        }
        populate()
    }

    private fun bindCategories(report: AdvancedAnalyticsReport) {
        binding.containerCategories.removeAllViews()
        val colors = shareColors(offset = 2)
        bindShareBar(binding.barCategories, report.categories.map { it.totalTime }, colors, report.categories.size)
        report.categories.forEachIndexed { index, category ->
            addRow(
                binding.containerCategories,
                category.category,
                preciseDuration(category.totalTime),
                progress = null,
                detail = joinDetails(
                    getString(R.string.analytics_share_of_time, (category.share * 100).roundToInt()),
                    resources.getQuantityString(R.plurals.analytics_apps_count, category.apps, category.apps)
                ),
                dotColor = shareDot(colors, index)
            )
        }
    }

    private fun bindWebsites(report: AdvancedAnalyticsReport) {
        binding.containerWebsites.removeAllViews()
        if (report.websites.isEmpty()) {
            addMessage(binding.containerWebsites, getString(R.string.analytics_no_websites))
            return
        }
        val colors = shareColors()
        bindShareBar(binding.barWebsites, report.websites.map { it.totalTime }, colors, report.websites.size)
        report.websites.take(WEBSITES_COUNT).forEachIndexed { index, site ->
            addRow(
                binding.containerWebsites,
                site.domain,
                preciseDuration(site.totalTime),
                progress = null,
                detail = joinDetails(
                    getString(R.string.analytics_share_of_browsing, (site.share * 100).roundToInt()),
                    getString(R.string.analytics_visited_on_days, site.daysVisited, report.dayCount),
                    if (site.peakHour >= 0) getString(R.string.analytics_busiest_around, hourLabel(site.peakHour)) else null
                ),
                dotColor = shareDot(colors, index)
            )
        }
    }

    // ---- Focus and short videos -------------------------------------------------------------

    private fun bindFocus(report: AdvancedAnalyticsReport) {
        val hasFocus = report.focusSessions > 0 || report.focusTime > 0L
        val hasPauses = report.intentCount > 0
        val nothing = !hasFocus && !hasPauses
        binding.textFocusNone.isVisible = nothing
        binding.containerFocusStats.isVisible = !nothing
        binding.containerFocusDetails.isVisible = !nothing
        binding.cardIntents.isVisible = !nothing && report.intentApps.isNotEmpty()
        binding.containerFocusStats.removeAllViews()
        binding.containerFocusDetails.removeAllViews()
        binding.containerIntents.removeAllViews()
        if (nothing) return

        addFigures(
            binding.containerFocusStats,
            listOf(
                Tile(
                    report.focusSessions.toString(),
                    getString(R.string.analytics_focus_sessions),
                    isZero = report.focusSessions == 0
                ),
                Tile(
                    preciseDuration(report.focusTime),
                    getString(R.string.analytics_focus_time),
                    isZero = report.focusTime <= 0L
                ),
                Tile(
                    report.focusCompleted.toString(),
                    getString(R.string.analytics_focus_finished),
                    isZero = report.focusCompleted == 0
                )
            )
        )
        addRow(binding.containerFocusDetails, getString(R.string.analytics_focus_ended_early), report.focusStopped.toString())
        addRow(binding.containerFocusDetails, getString(R.string.analytics_mindful_pauses), report.intentCount.toString())
        addRow(binding.containerFocusDetails, getString(R.string.analytics_time_unlocked), preciseDuration(report.intentUnlockedTime))

        if (report.intentApps.isEmpty()) {
            addMessage(binding.containerIntents, getString(R.string.analytics_no_intents))
            return
        }
        val max = report.intentApps.first().second.coerceAtLeast(1)
        report.intentApps.forEach { (pkg, count) ->
            val info = viewModel.appInfo(pkg)
            addRow(
                binding.containerIntents,
                info.label,
                resources.getQuantityString(R.plurals.analytics_pauses_count, count, count),
                progress = count.toFloat() / max,
                icon = info.icon
            )
        }
    }

    private fun bindReels(report: AdvancedAnalyticsReport) {
        val hasReels = report.reelCount > 0 || report.reelTime > 0L
        binding.containerReelStats.isVisible = hasReels
        binding.cardReels.isVisible = hasReels
        binding.textReelsNone.isVisible = !hasReels
        binding.containerReelStats.removeAllViews()
        binding.containerReels.removeAllViews()
        if (!hasReels) return

        val perVideo = if (report.reelCount > 0) report.reelTime / report.reelCount else 0L
        addFigures(
            binding.containerReelStats,
            listOf(
                Tile(report.reelCount.toString(), getString(R.string.analytics_reels_watched), isZero = report.reelCount == 0),
                Tile(preciseDuration(report.reelTime), getString(R.string.analytics_reels_time), isZero = report.reelTime <= 0L),
                Tile(getString(R.string.analytics_seconds, (perVideo / 1000L).toInt()), getString(R.string.analytics_reels_average))
            )
        )
        if (report.reelApps.isEmpty()) {
            addMessage(binding.containerReels, getString(R.string.analytics_no_reels))
            return
        }
        val colors = shareColors()
        bindShareBar(binding.barReels, report.reelApps.map { it.totalTime }, colors, report.reelApps.size)
        report.reelApps.forEachIndexed { index, reel ->
            val info = viewModel.appInfo(reel.packageName)
            addRow(
                binding.containerReels,
                info.label,
                preciseDuration(reel.totalTime),
                progress = null,
                detail = resources.getQuantityString(R.plurals.analytics_videos_count, reel.count, reel.count),
                icon = info.icon,
                dotColor = shareDot(colors, index)
            )
        }
    }

    // ---- Building blocks --------------------------------------------------------------------

    /** A supporting figure. [isZero] figures drop out: a zero beside a number is noise. */
    private data class Tile(
        val value: String,
        val label: String,
        val detail: String? = null,
        val isZero: Boolean = false
    )

    /** One large figure, its label under it, an optional caption, and at most three beside it. */
    private fun bindHero(
        card: ViewAnalyticsHeroBinding,
        value: String,
        label: String,
        caption: String?,
        figures: List<Tile>
    ) {
        card.heroValue.text = value
        card.heroLabel.text = label
        val shown = figures.take(3)
        // When every supporting figure is zero the row goes and the caption says why.
        val captionText =
            if (shown.all { it.isZero } && caption.isNullOrEmpty()) getString(R.string.analytics_no_activity)
            else caption
        card.heroCaption.isVisible = !captionText.isNullOrEmpty()
        card.heroCaption.text = captionText
        card.heroSupport.removeAllViews()
        addFigures(card.heroSupport, shown)
    }

    private fun addFigures(container: LinearLayout, figures: List<Tile>, perRow: Int = 3) {
        val shown = figures.filterNot { it.isZero }
        container.isVisible = shown.isNotEmpty()
        container.removeAllViews()
        if (shown.isEmpty()) return
        val muted = com.google.android.material.color.MaterialColors.getColor(
            container,
            com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        val strong = com.google.android.material.color.MaterialColors.getColor(
            container,
            com.google.android.material.R.attr.colorOnSurface
        )
        val gap = (6 * resources.displayMetrics.density).toInt()
        val separator = getString(R.string.analytics_detail_separator)
        shown.chunked(perRow).forEachIndexed { index, rowFigures ->
            val text = android.text.SpannableStringBuilder()
            rowFigures.forEachIndexed { i, figure ->
                if (i > 0) text.append(separator)
                val start = text.length
                text.append(figure.value)
                text.setSpan(
                    android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    start, text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                text.setSpan(
                    android.text.style.ForegroundColorSpan(strong),
                    start, text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                text.append(' ').append(figure.label)
                figure.detail?.let { text.append(' ').append(it) }
            }
            val line = android.widget.TextView(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (index > 0) topMargin = gap }
                setTextAppearance(R.style.TextAppearance_Material3_BodyMedium)
                setLineSpacing(0f, 1.15f)
                setTextColor(muted)
                this.text = text
            }
            container.addView(line)
        }
    }

    private fun addPartRow(container: LinearLayout, label: String, time: String, percent: String) {
        val row = ItemAnalyticsPartRowBinding.inflate(layoutInflater, container, false)
        row.partLabel.text = label
        row.partTime.text = time
        row.partPercent.text = percent
        container.addView(row.root)
    }

    private fun addRow(
        container: LinearLayout,
        label: CharSequence,
        value: String,
        progress: Float? = null,
        detail: String? = null,
        icon: android.graphics.drawable.Drawable? = null,
        detailSingleLine: Boolean = false,
        dotColor: Int? = null
    ): View {
        val row = ItemAnalyticsRowBinding.inflate(layoutInflater, container, false)
        row.rowDot.isVisible = dotColor != null
        dotColor?.let { color ->
            row.rowDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
        }
        row.rowLabel.text = label
        row.rowValue.text = value
        row.rowProgress.isVisible = progress != null
        progress?.let { row.rowProgress.setProgressCompat((it * 1000).roundToInt().coerceIn(0, 1000), true) }
        row.rowDetail.isVisible = !detail.isNullOrEmpty()
        row.rowDetail.maxLines = if (detailSingleLine) 1 else Int.MAX_VALUE
        row.rowDetail.text = detail
        row.rowIcon.isVisible = icon != null
        row.rowIcon.setImageDrawable(icon)
        container.addView(row.root)
        return row.root
    }

    /**
     * One bar split by share, the way a storage screen shows what takes the space, and a dot per
     * row in the same colour so the bar and the list are read together. [count] segments are
     * drawn; anything past the palette is folded into one last segment so the bar always adds up.
     */
    private fun bindShareBar(view: ShareBarView, times: List<Long>, colors: List<Int>, count: Int) {
        val shown = times.take(MAX_SHARE_SEGMENTS)
        val rest = times.drop(MAX_SHARE_SEGMENTS).sum()
        val segments = shown.mapIndexed { index, time ->
            ShareBarView.Segment(time.toFloat(), shareDot(colors, index) ?: colors.first())
        }.toMutableList()
        if (rest > 0L) segments += ShareBarView.Segment(rest.toFloat(), colors[colors.lastIndex])
        view.isVisible = segments.any { it.value > 0f } && count > 0
        view.setSegments(segments)
    }

    private fun shareDot(colors: List<Int>, index: Int): Int? =
        colors.getOrNull(index) ?: colors.lastOrNull()

    /**
     * Colours for a share bar, strongest first. [offset] rotates the palette so two bars on the
     * same tab do not look like the same series.
     */
    private fun shareColors(offset: Int = 0): List<Int> {
        val root = requireView()
        val primary = MaterialColors.getColor(root, com.google.android.material.R.attr.colorPrimary)
        val tertiary = MaterialColors.getColor(root, com.google.android.material.R.attr.colorTertiary)
        val secondary = MaterialColors.getColor(root, com.google.android.material.R.attr.colorSecondary)
        val palette = listOf(
            primary,
            tertiary,
            secondary,
            ColorUtils.setAlphaComponent(primary, 150),
            ColorUtils.setAlphaComponent(tertiary, 150),
            ColorUtils.setAlphaComponent(secondary, 150)
        )
        return palette.drop(offset % palette.size) + palette.take(offset % palette.size)
    }

    /**
     * A y-axis label. Every label on one axis uses the same unit, chosen from the axis maximum, so
     * a light day is not labelled "0 د" three times.
     */
    private fun axisFormatter(value: Float, axisMax: Float): String {
        val ms = value.toLong()
        if (ms <= 0L) return "0"
        return when {
            axisMax < 60_000f -> getString(R.string.analytics_seconds, (ms / 1_000L).toInt())
            axisMax < 3_600_000f -> getString(R.string.analytics_duration_m, ms / 60_000L)
            else -> getString(R.string.analytics_duration_h, ms / 3_600_000L)
        }
    }

    /** The legend under a chart names the range it is drawing, the same words as the chips. */
    private fun periodLabel(): String = when (viewModel.rangeDays) {
        14 -> getString(R.string.analytics_range_14)
        30 -> getString(R.string.analytics_range_30)
        90 -> getString(R.string.analytics_range_90)
        else -> getString(R.string.analytics_range_7)
    }

    private fun addMessage(container: LinearLayout, message: String) {
        val row = ItemAnalyticsRowBinding.inflate(layoutInflater, container, false)
        row.rowLabel.text = message
        row.rowLabel.maxLines = 3
        row.rowLabel.setTextColor(row.rowDetail.currentTextColor)
        row.rowProgress.isVisible = false
        container.addView(row.root)
    }

    private fun joinDetails(vararg parts: String?): String =
        parts.filterNot { it.isNullOrEmpty() }.joinToString(getString(R.string.analytics_detail_separator))

    // ---- Durations --------------------------------------------------------------------------

    private fun resetDurationGuard() {
        saidUnderMinute = false
    }

    /**
     * The figures at the top of a tab: a duration under a minute is said once, and any later one
     * is given in seconds instead of repeating the same phrase down the screen.
     */
    private fun shortDuration(ms: Long): String {
        if (ms >= 60_000L) return durationText(ms, full = false)
        if (!saidUnderMinute) {
            saidUnderMinute = true
            return getString(R.string.analytics_under_minute)
        }
        return preciseDuration(ms)
    }

    /** Rows and tap readouts: never repeats the under a minute phrase, seconds carry the value. */
    private fun preciseDuration(ms: Long): String =
        if (ms < 60_000L) getString(R.string.analytics_seconds, (ms / 1000L).toInt())
        else durationText(ms, full = false)

    private fun formatDurationLong(ms: Long): String = durationText(ms, full = true)

    /**
     * TimeTools.formatTime hardcodes English units ("1 hr 28 mins"), which read wrong inside an
     * Arabic sentence, so this screen builds its durations from string resources instead.
     */
    private fun durationText(ms: Long, full: Boolean): String {
        if (ms < 60_000L) return getString(R.string.analytics_under_minute)
        val totalMinutes = ms / 60_000L
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0L && minutes > 0L -> getString(
                if (full) R.string.analytics_duration_hm_long else R.string.analytics_duration_hm,
                hours,
                minutes
            )
            hours > 0L -> getString(
                if (full) R.string.analytics_duration_h_long else R.string.analytics_duration_h,
                hours
            )
            else -> getString(
                if (full) R.string.analytics_duration_m_long else R.string.analytics_duration_m,
                minutes
            )
        }
    }

    private fun hourLabel(hour: Int): String {
        if (hour < 0) return getString(R.string.analytics_none)
        val twelve = when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
        return getString(if (hour < 12) R.string.analytics_hour_am else R.string.analytics_hour_pm, twelve)
    }

    /** The short name of a part of day, for the one line that folds the empty parts together. */
    private fun shortPartLabel(label: String): String {
        val cut = label.indexOfFirst { it == ',' || it == '\u060C' || it == '\uFF0C' || it == '\u3001' }
        return if (cut > 0) label.substring(0, cut).trim() else label
    }

    private fun percentOf(part: Long, total: Long): Int =
        if (total <= 0L) 0 else (part * 100f / total).roundToInt()

    // ---- Chrome -----------------------------------------------------------------------------

    private fun setupTabs() {
        binding.analyticsTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                showTab(tab.position)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit

            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        showTab(binding.analyticsTabs.selectedTabPosition.coerceAtLeast(0))
    }

    private fun showTab(position: Int) {
        binding.tabOverview.isVisible = position == 0
        binding.tabTimes.isVisible = position == 1
        binding.tabApps.isVisible = position == 2
    }

    private fun setupCollapsibles() {
        setupCollapsible(binding.headerDays, binding.chevronDays, binding.bodyDays)
        setupCollapsible(binding.headerHow, binding.chevronHow, binding.bodyHow)
        setupCollapsible(binding.headerHours, binding.chevronHours, binding.bodyHours)
        setupCollapsible(binding.headerWeek, binding.chevronWeek, binding.bodyWeek)
        setupCollapsible(binding.headerFocus, binding.chevronFocus, binding.focusBody)
        setupCollapsible(binding.headerApps, binding.chevronApps, binding.bodyApps)
        setupCollapsible(binding.headerCategories, binding.chevronCategories, binding.bodyCategories)
        setupCollapsible(binding.headerWebsites, binding.chevronWebsites, binding.bodyWebsites)
        setupCollapsible(binding.headerReels, binding.chevronReels, binding.reelsBody)
    }

    private fun setupCollapsible(header: View, chevron: View, vararg bodies: View) {
        // Every section header in analytics is a disclosure, so it opens on the same
        // height animation and chevron turn as every other one in the app.
        header.setOnClickListener {
            bodies.forEach { body ->
                neth.iecal.curbox.ui.motion.MotionExpand.toggle(
                    header,
                    body,
                    if (body === bodies.first()) chevron else null
                )
            }
        }
        chevron.rotation = if (bodies.first().isVisible) 180f else 0f
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val FRAGMENT_ID = "advanced_analytics_fragment"
        private const val APPS_PREVIEW_COUNT = 10

        /** One segment per app or category the share bar can name; the rest fold into the last. */
        private const val MAX_SHARE_SEGMENTS = 6
        private const val WEBSITES_COUNT = 25
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        private val weekdayFormat = DateTimeFormatter.ofPattern("EEE")
        private val dayNumberFormat = DateTimeFormatter.ofPattern("d")
    }
}
