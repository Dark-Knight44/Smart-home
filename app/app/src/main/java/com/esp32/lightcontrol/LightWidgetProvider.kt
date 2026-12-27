package com.esp32.lightcontrol

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.ContextCompat

class LightWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val manager = (context.applicationContext as LightControlApp).espNetworkManager
        val state = manager.uiState.value
        appWidgetIds.forEach { appWidgetId ->
            updateSingleWidget(context, appWidgetManager, appWidgetId, state)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        val action = when (intent.action) {
            ACTION_WIDGET_ON -> EspNetworkManager.WidgetAction.TURN_ON
            ACTION_WIDGET_OFF -> EspNetworkManager.WidgetAction.TURN_OFF
            ACTION_WIDGET_REFRESH -> EspNetworkManager.WidgetAction.REFRESH
            else -> return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        Thread {
            try {
                val manager = (appContext as LightControlApp).espNetworkManager
                val (_, message) = manager.performWidgetActionBlocking(action)
                val appWidgetManager = AppWidgetManager.getInstance(appContext)
                val ids = appWidgetManager.getAppWidgetIds(
                    ComponentName(appContext, LightWidgetProvider::class.java)
                )
                val state = manager.uiState.value
                ids.forEach { id ->
                    updateSingleWidget(appContext, appWidgetManager, id, state, overrideStatus = message)
                }
            } finally {
                pendingResult.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_WIDGET_ON = "com.esp32.lightcontrol.ACTION_WIDGET_ON"
        const val ACTION_WIDGET_OFF = "com.esp32.lightcontrol.ACTION_WIDGET_OFF"
        const val ACTION_WIDGET_REFRESH = "com.esp32.lightcontrol.ACTION_WIDGET_REFRESH"

        fun notifyStateChanged(context: Context) {
            val appContext = context.applicationContext
            val appWidgetManager = AppWidgetManager.getInstance(appContext)
            val ids = appWidgetManager.getAppWidgetIds(
                ComponentName(appContext, LightWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return

            val manager = (appContext as LightControlApp).espNetworkManager
            val state = manager.uiState.value
            ids.forEach { id ->
                updateSingleWidget(appContext, appWidgetManager, id, state)
            }
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            state: EspUiState,
            overrideStatus: String? = null
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_light_control)

            val statusText = overrideStatus ?: when {
                !state.isEspConnected -> context.getString(R.string.esp_disconnected)
                state.lightState == LightState.ON -> "Light is ON"
                state.lightState == LightState.OFF -> "Light is OFF"
                else -> context.getString(R.string.esp_connected)
            }

            val statusColor = when {
                !state.isEspConnected -> R.color.fg_muted
                state.lightState == LightState.ON -> R.color.accent_on
                state.lightState == LightState.OFF -> R.color.accent_off
                else -> R.color.fg_muted
            }

            views.setTextViewText(R.id.widgetStatus, statusText)
            views.setTextColor(R.id.widgetStatus, ContextCompat.getColor(context, statusColor))

            val openAppIntent = Intent(context, MainActivity::class.java)
            val openAppPi = PendingIntent.getActivity(
                context,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetInfoArea, openAppPi)

            views.setOnClickPendingIntent(
                R.id.widgetBtnOn,
                actionPendingIntent(context, ACTION_WIDGET_ON, 1)
            )
            views.setOnClickPendingIntent(
                R.id.widgetBtnOff,
                actionPendingIntent(context, ACTION_WIDGET_OFF, 2)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun actionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, LightWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
