package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R

class PaperPulseWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, appWidgetId)
        }
        WidgetRefreshWorker.schedulePeriodic(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            WidgetRefreshWorker.enqueueImmediate(context)
            pushUpdateToAllWidgets(context)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.example.widget.ACTION_REFRESH"

        private const val COLOR_BULLISH = 0xFF22C55E.toInt()
        private const val COLOR_BEARISH = 0xFFEF4444.toInt()

        fun pushUpdateToAllWidgets(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val component = ComponentName(context, PaperPulseWidgetProvider::class.java)
                val ids = manager.getAppWidgetIds(component)
                for (id in ids) {
                    updateSingleWidget(context, manager, id)
                }
            }
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val snap = WidgetSnapshotStore.load(context)
            val views = RemoteViews(context.packageName, R.layout.widget_paperpulse)

            views.setTextViewText(R.id.widget_title, "RuVaiRa Fintech • ${snap.activeBookLabel}")
            views.setTextViewText(
                R.id.widget_positions_badge,
                "${snap.openPositionsCount} open"
            )
            views.setTextViewText(R.id.widget_inr_pnl, snap.inrNetPnlText)
            views.setTextColor(
                R.id.widget_inr_pnl,
                if (snap.inrPositive) COLOR_BULLISH else COLOR_BEARISH
            )
            views.setTextViewText(R.id.widget_usd_pnl, snap.usdNetPnlText)
            views.setTextColor(
                R.id.widget_usd_pnl,
                if (snap.usdPositive) COLOR_BULLISH else COLOR_BEARISH
            )
            views.setTextViewText(R.id.widget_updated, snap.updatedLabel)

            val rows = listOf(
                Triple(R.id.widget_row_1, Triple(R.id.widget_sym_1, R.id.widget_px_1, R.id.widget_chg_1), 0),
                Triple(R.id.widget_row_2, Triple(R.id.widget_sym_2, R.id.widget_px_2, R.id.widget_chg_2), 1),
                Triple(R.id.widget_row_3, Triple(R.id.widget_sym_3, R.id.widget_px_3, R.id.widget_chg_3), 2)
            )
            for ((rowId, cellIds, index) in rows) {
                val ticker = snap.tickers.getOrNull(index)
                if (ticker == null) {
                    views.setViewVisibility(rowId, View.GONE)
                } else {
                    views.setViewVisibility(rowId, View.VISIBLE)
                    views.setTextViewText(cellIds.first, ticker.symbol)
                    views.setTextViewText(cellIds.second, ticker.priceText)
                    views.setTextViewText(cellIds.third, ticker.changeText)
                    views.setTextColor(
                        cellIds.third,
                        if (ticker.isUp) COLOR_BULLISH else COLOR_BEARISH
                    )
                }
            }

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val launchPending = PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, launchPending)

            val refreshIntent = Intent(context, PaperPulseWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                1,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh_btn, refreshPending)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
