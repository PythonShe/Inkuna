package app.inkuna.android.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.DateFormat
import android.transition.TransitionManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.core.net.toUri
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.inkuna.android.BuildConfig
import app.inkuna.android.R
import app.inkuna.android.model.AppSettings
import app.inkuna.android.ui.theme.InkPalette
import app.inkuna.android.ui.theme.InkText
import app.inkuna.android.ui.theme.ReadingTheme
import app.inkuna.android.ui.theme.bindPalette
import app.inkuna.android.ui.theme.textStyle
import app.inkuna.android.ui.view.MATCH
import app.inkuna.android.ui.view.PILL_RADIUS
import app.inkuna.android.ui.view.WRAP
import app.inkuna.android.ui.view.dp
import app.inkuna.android.ui.view.dpF
import app.inkuna.android.ui.view.inkShadow
import app.inkuna.android.ui.view.roundedFill
import app.inkuna.android.ui.view.roundedOutline
import app.inkuna.android.ui.widget.GroupCard
import app.inkuna.android.ui.widget.inkColors
import app.inkuna.android.ui.widget.GroupHairline
import app.inkuna.android.ui.widget.InkSheetFragment
import app.inkuna.android.ui.widget.SheetCloseButton
import app.inkuna.android.ui.widget.eyebrowText
import app.inkuna.android.ui.widget.inkText
import app.inkuna.android.ui.widget.selectableBackground
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import java.util.Calendar
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Hidden until accounts are real; see the TODO(accounts) at the group. */
private const val SHOW_ACCOUNT_SETTINGS = false

/**
 * The Account sheet, the design's newest settings page: the purely local
 * profile, preferences (evening reminder, night mode, haptics), account
 * editing, the Android-only in-app updater, and About.
 */
class SettingsSheetFragment : InkSheetFragment() {

    // Activity-scoped: an update download must outlive the sheet.
    private val model: SettingsViewModel by activityViewModels()

    // Turning the reminder on needs notification permission first; a
    // declined request leaves the switch (and the stored choice) off.
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) model.setEveningReminder(true) else reminder.switch.isChecked = false
    }

    /** The night switch's optimistic position while the deferred flip is
     *  in flight; cleared once the committed theme lands. */
    private var pendingNight: Boolean? = null
    private var lastTheme: ReadingTheme? = null

    private lateinit var name: TextView
    private lateinit var email: TextView
    private lateinit var avatar: TextView
    private lateinit var avatarIcon: ImageView
    private lateinit var reminder: ToggleRow
    private lateinit var reminderTime: LinearLayout
    private lateinit var reminderValue: TextView
    private lateinit var night: ToggleRow
    private lateinit var haptics: ToggleRow
    private lateinit var update: UpdateRow
    private lateinit var preferences: GroupCard

    override fun createContent(context: Context, savedInstanceState: Bundle?): View {
        // The VM outlives the sheet; every opening starts from a fresh
        // "current version" line instead of a stale check verdict.
        if (savedInstanceState == null) model.resetUpdateState()
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                context.inkText(InkText.title, getString(R.string.settings_title)) { it.textDisplay }
                    .apply { isAccessibilityHeading = true },
                LinearLayout.LayoutParams(0, WRAP, 1f),
            )
            addView(SheetCloseButton(context).apply { setOnClickListener { close() } })
        })
        column.addView(profileCard(context), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(20) })

        column.addView(
            context.eyebrowText(getString(R.string.settings_preferences)),
            LinearLayout.LayoutParams(WRAP, WRAP).apply {
                topMargin = dp(24)
                bottomMargin = dp(10)
            },
        )
        reminder = ToggleRow(
            context, R.drawable.ic_notifications,
            getString(R.string.settings_reminder), getString(R.string.settings_reminder_sub),
        ) { on ->
            when {
                !on -> model.setEveningReminder(false)
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED -> model.setEveningReminder(true)
                else -> permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        // Only meaningful while the reminder is on; it slides away with the
        // toggle, keeping the group one glance long.
        reminderValue = context.inkText(InkText.ui) { it.accentText }
        reminderTime = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(GroupHairline(context))
            addView(row(context, R.drawable.ic_schedule, getString(R.string.settings_reminder_time), reminderValue) {
                pickReminderTime()
            })
        }
        // The flip waits for the thumb to land, like iOS: a whole-app theme
        // change mid-animation reads as a blink.
        night = ToggleRow(
            context, R.drawable.ic_dark_mode,
            getString(R.string.settings_night), getString(ReadingTheme.Moon.subtitleRes),
        ) { on ->
            pendingNight = on
            model.setNightModeDeferred(on)
        }
        haptics = ToggleRow(
            context, R.drawable.ic_vibration,
            getString(R.string.settings_haptics), getString(R.string.settings_haptics_sub),
        ) { on -> model.setHaptics(on) }
        preferences = GroupCard(context).apply {
            addView(reminder)
            addView(reminderTime)
            addView(GroupHairline(context))
            addView(night)
            addView(GroupHairline(context))
            addView(haptics)
            // TODO(accounts): the design's "Redeem a code" row needs a
            // redemption backend; the account is purely local today.
        }
        column.addView(preferences, LinearLayout.LayoutParams(MATCH, WRAP))

        // TODO(accounts): the Account settings group is hidden until
        // accounts are real; the local name/email editing it offered isn't
        // worth a settings entry on its own (and the design's "Sign out" row
        // waits on a real backend anyway). Flip the flag when accounts land;
        // the editor dialog stays wired.
        if (SHOW_ACCOUNT_SETTINGS) {
            column.addView(GroupCard(context).apply {
                addView(row(context, R.drawable.ic_manage_accounts, getString(R.string.settings_account_settings), chevron(context)) {
                    editAccount()
                })
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(24) })
        }

        update = UpdateRow(context)
        column.addView(GroupCard(context).apply {
            addView(update)
            addView(GroupHairline(context))
            addView(row(context, R.drawable.ic_info, getString(R.string.settings_about), chevron(context)) {
                openWebPage(context, "https://inkuna.app")
            })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(24) })

        column.addView(
            context.inkText(InkText.caption, getString(R.string.settings_footer, BuildConfig.VERSION_NAME)) {
                it.textTertiary
            }.apply { gravity = Gravity.CENTER_HORIZONTAL },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(32) },
        )
        // Taller than a phone in landscape: the sheet scrolls, and the
        // bottom padding (which the sheet grows by the navigation bar)
        // scrolls with it.
        return NestedScrollView(context).apply {
            clipToPadding = false
            setPadding(dp(20), 0, dp(20), dp(40))
            addView(column)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.snapshot.combine(model.updateState) { s, u -> s to u }.collect { (snapshot, updateState) ->
                    render(snapshot)
                    update.render(updateState)
                }
            }
        }
    }

    private fun render(snapshot: AppSettings.Snapshot) {
        val nameText = snapshot.accountName
        name.text = nameText.ifEmpty { getString(R.string.settings_default_name) }
        email.text = snapshot.accountEmail.ifEmpty { getString(R.string.settings_local_account) }
        val initial = nameText.firstOrNull()
        avatar.text = initial?.uppercase()
        avatar.visibility = if (initial != null) View.VISIBLE else View.GONE
        avatarIcon.visibility = if (initial == null) View.VISIBLE else View.GONE

        if (snapshot.readingTheme != lastTheme) {
            lastTheme = snapshot.readingTheme
            pendingNight = null
        }
        val showTime = snapshot.eveningReminder
        if ((reminderTime.visibility == View.VISIBLE) != showTime && reminderTime.isLaidOut) {
            TransitionManager.beginDelayedTransition(preferences)
        }
        reminderTime.visibility = if (showTime) View.VISIBLE else View.GONE
        reminderValue.text = formatReminderTime(requireContext(), snapshot.reminderMinutes)
        reminder.setChecked(snapshot.eveningReminder)
        night.setChecked(pendingNight ?: snapshot.readingTheme.isNight)
        haptics.setChecked(snapshot.haptics)
    }

    /** Avatar plus name/email; empty fields render the local-account
     *  stand-ins. */
    private fun profileCard(context: Context): View {
        avatar = context.inkText(InkText.heading) { it.textSecondary }.apply { gravity = Gravity.CENTER }
        avatarIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_person)
            bindPalette { imageTintList = ColorStateList.valueOf(it.textTertiary) }
        }
        val disc = FrameLayout(context).apply {
            val fill = roundedFill(0, PILL_RADIUS)
            background = fill
            bindPalette { fill.setColor(it.bgRecessed) }
            addView(avatar, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            addView(avatarIcon, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }
        name = context.inkText(InkText.heading) { it.textDisplay }
        email = context.inkText(InkText.caption) { it.textTertiary }
        val fill = roundedFill(0, dpF(16f))
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = fill
            roundedOutline(dpF(16f))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(disc, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(name)
                addView(email, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) })
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(16) })
            bindPalette {
                fill.setColor(it.bgSurface)
                inkShadow(4f, it)
            }
        }
    }

    /** The reading-hour picker, committed only on Save. */
    private fun pickReminderTime() {
        val minutes = model.snapshot.value.reminderMinutes
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(if (DateFormat.is24HourFormat(requireContext())) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
            .setHour(minutes / 60)
            .setMinute(minutes % 60)
            .setTitleText(R.string.settings_reminder_time)
            .setPositiveButtonText(R.string.settings_save)
            .setNegativeButtonText(R.string.settings_cancel)
            .build()
        picker.addOnPositiveButtonClickListener { model.setReminderMinutes(picker.hour * 60 + picker.minute) }
        picker.show(childFragmentManager, "reminderTime")
    }

    private fun editAccount() {
        val context = requireContext()
        val snapshot = model.snapshot.value
        fun field(hint: Int, value: String) = TextInputLayout(context).apply {
            this.hint = getString(hint)
            addView(TextInputEditText(this.context).apply {
                setText(value)
                isSingleLine = true
            })
        }
        val nameField = field(R.string.settings_edit_name, snapshot.accountName)
        val emailField = field(R.string.settings_edit_email, snapshot.accountEmail)
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(nameField)
            addView(emailField, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_account_settings)
            .setView(form)
            .setPositiveButton(R.string.settings_save) { _, _ ->
                model.setAccount(nameField.editText?.text.toString(), emailField.editText?.text.toString())
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    /** A tappable row: icon, title, and a trailing view (a value or a
     *  disclosure chevron). */
    private fun row(context: Context, @DrawableRes icon: Int, title: String, trailing: View, onClick: () -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = context.selectableBackground()
            addView(rowIcon(context, icon))
            addView(
                context.inkText(InkText.ui, title) { it.textDisplay },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) },
            )
            addView(trailing, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(16) })
            setOnClickListener { onClick() }
        }

    private fun chevron(context: Context) = ImageView(context).apply {
        setImageResource(R.drawable.ic_chevron_right)
        layoutParams = ViewGroup.LayoutParams(dp(18), dp(18))
        bindPalette { imageTintList = ColorStateList.valueOf(it.textTertiary) }
    }

    /** A preference with a switch, the whole row toggling it. */
    private inner class ToggleRow(
        context: Context,
        @DrawableRes icon: Int,
        title: String,
        subtitle: String,
        private val onChange: (Boolean) -> Unit,
    ) : LinearLayout(context) {
        val switch = MaterialSwitch(context)
        private var palette: InkPalette? = null

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            addView(rowIcon(context, icon))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(context.inkText(InkText.ui, title) { it.textDisplay })
                addView(
                    context.inkText(InkText.caption, subtitle) { it.textTertiary },
                    LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) },
                )
            }, LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) })
            addView(switch, LayoutParams(WRAP, WRAP).apply { marginStart = dp(16) })
            switch.setOnCheckedChangeListener { _, checked -> onChange(checked) }
            switch.inkColors()
        }

        /** Sets the switch from state without reporting it as a change. */
        fun setChecked(checked: Boolean) {
            if (switch.isChecked == checked) return
            switch.setOnCheckedChangeListener(null)
            switch.isChecked = checked
            switch.setOnCheckedChangeListener { _, on -> onChange(on) }
        }
    }

    /** The App updates row: current version or check outcome, and its
     *  action. The spinner holds the pill's slot so the row doesn't reflow
     *  while a check (up to its 10s+10s timeouts) is in flight. */
    private inner class UpdateRow(context: Context) : LinearLayout(context) {
        private val subtitle = context.inkText(InkText.caption) { it.textTertiary }
        private val pillFill = roundedFill(0, PILL_RADIUS)
        private val pill = context.inkText(InkText.caption) { it.accentText }.apply {
            background = pillFill
            setPadding(dp(14), dp(7), dp(14), dp(7))
            bindPalette { pillFill.setColor(it.accentSoft) }
        }
        private val spinner = CircularProgressIndicator(context).apply {
            indicatorSize = dp(18)
            trackThickness = dp(2)
            bindPalette { setIndicatorColor(it.accentText) }
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(rowIcon(context, R.drawable.ic_system_update))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(context.inkText(InkText.ui, getString(R.string.settings_updates)) { it.textDisplay })
                addView(subtitle, LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) })
            }, LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) })
            addView(FrameLayout(context).apply {
                addView(pill, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                addView(spinner, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            }, LayoutParams(WRAP, WRAP).apply { marginStart = dp(16) })
        }

        fun render(state: SettingsViewModel.UpdateState) {
            subtitle.text = when (state) {
                SettingsViewModel.UpdateState.Idle -> getString(R.string.settings_update_current, BuildConfig.VERSION_NAME)
                SettingsViewModel.UpdateState.Checking -> getString(R.string.settings_update_checking)
                SettingsViewModel.UpdateState.UpToDate -> getString(R.string.settings_update_uptodate)
                is SettingsViewModel.UpdateState.Available -> getString(R.string.settings_update_available, state.versionName)
                is SettingsViewModel.UpdateState.Downloading -> getString(R.string.settings_update_downloading, state.percent)
                SettingsViewModel.UpdateState.Installing -> getString(R.string.settings_update_installing)
                SettingsViewModel.UpdateState.Failed -> getString(R.string.settings_update_failed)
                SettingsViewModel.UpdateState.DownloadFailed -> getString(R.string.settings_update_download_failed)
                SettingsViewModel.UpdateState.InstallFailed -> getString(R.string.settings_update_install_failed)
            }
            val busy = state == SettingsViewModel.UpdateState.Checking ||
                state == SettingsViewModel.UpdateState.Installing ||
                state is SettingsViewModel.UpdateState.Downloading
            spinner.visibility = if (busy) View.VISIBLE else View.INVISIBLE
            pill.visibility = if (busy) View.INVISIBLE else View.VISIBLE
            if (state is SettingsViewModel.UpdateState.Downloading) {
                spinner.isIndeterminate = false
                spinner.setProgressCompat(state.percent, true)
            } else {
                spinner.isIndeterminate = true
            }
            if (state is SettingsViewModel.UpdateState.Available) {
                pill.text = getString(R.string.settings_update_get)
                pill.setOnClickListener {
                    // Releases always ship an APK asset; the browser page is
                    // the fallback should one ever lack it.
                    if (state.apkUrl != null) model.downloadAndInstall() else openWebPage(context, state.url)
                }
            } else {
                pill.text = getString(R.string.settings_update_check)
                pill.setOnClickListener { model.checkForUpdate() }
            }
        }
    }

    private fun rowIcon(context: Context, @DrawableRes icon: Int) = ImageView(context).apply {
        setImageResource(icon)
        layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        bindPalette { imageTintList = ColorStateList.valueOf(it.textSecondary) }
    }

    companion object {
        const val TAG = "settings"
    }
}

/** The stored reading hour in the device's clock format (12/24h). */
private fun formatReminderTime(context: Context, minutes: Int): String {
    val calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minutes / 60)
        set(Calendar.MINUTE, minutes % 60)
    }
    return DateFormat.getTimeFormat(context).format(calendar.time)
}

/** A browserless device turns the tap into a no-op instead of a crash. */
private fun openWebPage(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // Nothing can render the page; swallowing beats taking the app down.
    }
}
