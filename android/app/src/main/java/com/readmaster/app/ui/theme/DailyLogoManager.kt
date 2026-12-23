package com.readmaster.app.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.util.concurrent.TimeUnit

enum class PageLoftLogoVariant(
    val id: String,
    val label: String,
    val aliasClassName: String,
    val bookColorHex: Long,
    val barsColorHex: Long
) {
    CORAL(
        id = "coral",
        label = "Terracotta Coral",
        aliasClassName = "com.readmaster.app.LauncherCoral",
        bookColorHex = 0xFFDE532EL,
        barsColorHex = 0xFFFAF3E8L
    ),
    GREEN(
        id = "green",
        label = "Forest Emerald",
        aliasClassName = "com.readmaster.app.LauncherGreen",
        bookColorHex = 0xFF176338L,
        barsColorHex = 0xFFFCE68BL
    ),
    BLUE(
        id = "blue",
        label = "Ocean Sapphire",
        aliasClassName = "com.readmaster.app.LauncherBlue",
        bookColorHex = 0xFF0369A1L,
        barsColorHex = 0xFFFFFFFFL
    ),
    MAGENTA(
        id = "magenta",
        label = "Berry Magenta",
        aliasClassName = "com.readmaster.app.LauncherMagenta",
        bookColorHex = 0xFFBC175CL,
        barsColorHex = 0xFFFFFFFFL
    );

    companion object {
        fun fromId(id: String?): PageLoftLogoVariant =
            entries.firstOrNull { it.id == id } ?: CORAL
    }
}

object DailyLogoManager {
    private const val PREF_NAME = "lipi_reading_prefs"
    private const val KEY_AUTO_ROTATE = "pref_logo_auto_daily"
    private const val KEY_MANUAL_VARIANT = "pref_logo_manual_variant"
    private const val WORK_NAME = "pageloft_daily_logo_rotation"

    fun dailyVariantForEpochDay(epochDay: Long): PageLoftLogoVariant {
        val values = PageLoftLogoVariant.entries
        val idx = ((epochDay % values.size) + values.size) % values.size
        return values[idx.toInt()]
    }

    fun isAutoRotateEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_ROTATE, true)
    }

    fun setAutoRotateEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_ROTATE, enabled)
            .apply()
    }

    fun setManualVariant(context: Context, variant: PageLoftLogoVariant) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_ROTATE, false)
            .putString(KEY_MANUAL_VARIANT, variant.id)
            .apply()
    }

    fun resolveActiveVariant(
        context: Context,
        epochDay: Long = LocalDate.now().toEpochDay()
    ): PageLoftLogoVariant {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val auto = prefs.getBoolean(KEY_AUTO_ROTATE, true)
        return if (auto) {
            dailyVariantForEpochDay(epochDay)
        } else {
            PageLoftLogoVariant.fromId(prefs.getString(KEY_MANUAL_VARIANT, null))
        }
    }

    /**
     * Switches the active Android launcher `<activity-alias>` safely so the home-screen app icon
     * rotates cleanly across the 4 PageLoft book emblem colors without disrupting active reading.
     */
    fun applyLauncherIcon(context: Context, target: PageLoftLogoVariant = resolveActiveVariant(context)): Boolean {
        val appContext = context.applicationContext
        val pm = appContext.packageManager
        val pkg = appContext.packageName
        var changed = false

        val targetComponent = ComponentName(pkg, target.aliasClassName)
        if (pm.getComponentEnabledSetting(targetComponent) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            pm.setComponentEnabledSetting(
                targetComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            changed = true
        }

        PageLoftLogoVariant.entries.forEach { variant ->
            if (variant != target) {
                val comp = ComponentName(pkg, variant.aliasClassName)
                val state = pm.getComponentEnabledSetting(comp)
                if (state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        comp,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                    changed = true
                }
            }
        }
        return changed
    }

    fun scheduleDailyRotation(context: Context) {
        val request = PeriodicWorkRequestBuilder<DailyLogoWorker>(12, TimeUnit.HOURS).build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}

class DailyLogoWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            DailyLogoManager.applyLauncherIcon(applicationContext)
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }
}

/**
 * Pixel-accurate vector Compose emblem matching the 4 uploaded PageLoft book logos.
 */
@Composable
fun PageLoftBookLogo(
    variant: PageLoftLogoVariant,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    cornerRadius: Dp = 10.dp,
    borderColor: Color = Color(0xFFE2E8F0)
) {
    val bookColor = Color(variant.bookColorHex)
    val barsColor = Color(variant.barsColorHex)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(Color.White)
            .border(1.dp, borderColor, RoundedCornerShape(cornerRadius))
            .padding((size.value * 0.14f).dp)
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = this.size.width
            val h = this.size.height

            val cx = w * 0.50f
            val topCenterY = h * 0.22f
            val topOuterY = h * 0.14f
            val bottomOuterY = h * 0.85f
            val bottomTipY = h * 0.94f
            val leftX = w * 0.05f
            val rightX = w * 0.95f

            val bookPath = Path().apply {
                moveTo(cx, topCenterY)
                cubicTo(w * 0.34f, h * 0.10f, w * 0.19f, h * 0.09f, leftX, topOuterY)
                lineTo(leftX, bottomOuterY)
                cubicTo(w * 0.19f, h * 0.78f, w * 0.34f, h * 0.80f, cx, bottomTipY)
                cubicTo(w * 0.66f, h * 0.80f, w * 0.81f, h * 0.78f, rightX, bottomOuterY)
                lineTo(rightX, topOuterY)
                cubicTo(w * 0.81f, h * 0.09f, w * 0.66f, h * 0.10f, cx, topCenterY)
                close()
            }
            drawPath(path = bookPath, color = bookColor)

            // Crisp rounded white spine
            drawLine(
                color = Color.White,
                start = Offset(cx, topCenterY),
                end = Offset(cx, bottomTipY - h * 0.04f),
                strokeWidth = (w * 0.048f).coerceAtLeast(1.5f),
                cap = StrokeCap.Round
            )

            // Two horizontal rounded bars on the right page
            val barStroke = (h * 0.105f).coerceAtLeast(2f)
            val barStartX = w * 0.625f
            drawLine(
                color = barsColor,
                start = Offset(barStartX, h * 0.44f),
                end = Offset(w * 0.825f, h * 0.44f),
                strokeWidth = barStroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color = barsColor,
                start = Offset(barStartX, h * 0.62f),
                end = Offset(w * 0.755f, h * 0.62f),
                strokeWidth = barStroke,
                cap = StrokeCap.Round
            )
        }
    }
}
