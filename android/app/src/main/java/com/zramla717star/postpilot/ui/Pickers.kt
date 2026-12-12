package com.zramla717star.postpilot.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.Typeface
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import com.zramla717star.postpilot.R
import com.zramla717star.postpilot.data.ScheduleTime
import java.util.Calendar

/**
 * Shared date/time pickers for both scheduling flows (Studio
 * send-to-queue dialog and Add a Post), v1.3.5.
 *
 * Device bug being fixed: on Ramla's phone the date picker's OK
 * button appeared grey/disabled or disappeared, so a chosen date
 * could not be confirmed. Contributing causes in the old code:
 *  - The pickers inherited the app theme, whose android:buttonStyle
 *    is the navy primary CTA (filled background, 52dp min height,
 *    white-text selector with a muted disabled state). Dialog
 *    button bars on some OEM builds pick that style up, making
 *    OK/Cancel look disabled or rendering them oddly.
 *  - The keyboard was hidden and the picker shown in the same
 *    frame; the still-animating keyboard could cover/shift the
 *    picker window and hide its buttons.
 *  - No minDate at all, so past days were selectable and only
 *    rejected later, confusingly.
 *
 * Fixes: explicit Material dialog theme (see
 * Theme.PostPilot.Dialog in themes.xml, wired as
 * datePickerDialogTheme/timePickerDialogTheme/alertDialogTheme),
 * OK/Cancel force-enabled and restyled on show, keyboard hidden
 * first and the picker shown after it settles, picker window set
 * to never raise the keyboard, and minDate normalized to the
 * start of today so today/future are always confirmable.
 */
object Pickers {

    private fun hideKeyboard(activity: Activity) {
        val focus = activity.currentFocus
        val token = focus?.windowToken
            ?: activity.window?.decorView?.windowToken
        if (token != null) {
            val imm = activity.getSystemService(Activity.INPUT_METHOD_SERVICE)
                as? InputMethodManager
            imm?.hideSoftInputFromWindow(token, 0)
        }
        focus?.clearFocus()
    }

    /** Make OK/Cancel unmistakably visible and tappable, whatever
     *  the OEM dialog implementation did with the theme. */
    private fun fixDialogButtons(activity: Activity, dialog: AlertDialog) {
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE)
            .forEach { which ->
                val button = dialog.getButton(which) ?: return@forEach
                button.isEnabled = true
                button.visibility = View.VISIBLE
                button.isAllCaps = false
                button.setTypeface(button.typeface, Typeface.BOLD)
                button.setTextColor(activity.getColor(R.color.blue))
                button.setBackgroundColor(0x00000000)
                val density = activity.resources.displayMetrics.density
                button.minHeight = (48 * density).toInt()
                button.minimumHeight = (48 * density).toInt()
                button.setPadding(
                    (16 * density).toInt(), button.paddingTop,
                    (16 * density).toInt(), button.paddingBottom
                )
            }
    }

    private fun prepareWindow(dialog: AlertDialog) {
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        )
    }

    /** Show the picker after the keyboard has had a moment to
     *  finish hiding, so it cannot cover the dialog buttons. */
    private fun showAfterKeyboardSettles(activity: Activity, dialog: AlertDialog) {
        hideKeyboard(activity)
        val decor = activity.window?.decorView
        if (decor != null) {
            decor.postDelayed({ if (!activity.isFinishing) dialog.show() }, 200)
        } else {
            dialog.show()
        }
    }

    /**
     * Date picker starting at [initialMillis]. Past days are
     * greyed out (minDate = start of today, normalized); today
     * and every future day are selectable and OK stays enabled.
     * [onPicked] receives midnight of the chosen day.
     */
    fun showDatePicker(
        activity: Activity,
        initialMillis: Long,
        onPicked: (dayMillis: Long) -> Unit
    ) {
        val cal = Calendar.getInstance().apply { timeInMillis = initialMillis }
        val dialog = DatePickerDialog(
            activity,
            R.style.Theme_PostPilot_Dialog,
            { _, year, month, day ->
                val picked = Calendar.getInstance().apply {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, day)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                onPicked(picked.timeInMillis)
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        )
        dialog.datePicker.minDate =
            ScheduleTime.startOfDayMillis(System.currentTimeMillis())
        prepareWindow(dialog)
        dialog.setOnShowListener { fixDialogButtons(activity, dialog) }
        showAfterKeyboardSettles(activity, dialog)
    }

    /**
     * 12-hour time picker (AM/PM always shown) starting at
     * [hourOfDay]:[minute]. OK/Cancel always visible and enabled.
     */
    fun showTimePicker(
        activity: Activity,
        hourOfDay: Int,
        minute: Int,
        onPicked: (hourOfDay: Int, minute: Int) -> Unit
    ) {
        val dialog = TimePickerDialog(
            activity,
            R.style.Theme_PostPilot_Dialog,
            { _, hour, min -> onPicked(hour, min) },
            hourOfDay,
            minute,
            false // 12-hour clock, AM/PM shown
        )
        prepareWindow(dialog)
        dialog.setOnShowListener { fixDialogButtons(activity, dialog) }
        showAfterKeyboardSettles(activity, dialog)
    }
}
