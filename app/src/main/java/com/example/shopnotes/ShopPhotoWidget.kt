package com.example.shopnotes

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider

/**
 * "Shop Photo" 1x1 button: each tap takes one timestamped, geotagged photo for the
 * active shop (via CaptureActivity), the proof-of-visit photo the shops require.
 * It is labelled "Shop Photo" with a camera icon, so it is plainly a camera.
 */
class ShopPhotoWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            Column(
                GlanceModifier.fillMaxSize()
                    .background(ColorProvider(Color(0xFF2B2B2B)))
                    .cornerRadius(16.dp)
                    .padding(4.dp)
                    .clickable(actionStartActivity(Intent(context, CaptureActivity::class.java))),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(ImageProvider(R.drawable.ic_shop_photo), contentDescription = "Shop photo", modifier = GlanceModifier.size(22.dp))
                Text("Photo", style = TextStyle(color = ColorProvider(Color.White), fontSize = 11.sp))
            }
        }
    }
}

class ShopPhotoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ShopPhotoWidget()
    // First one added / last one removed: the app's "Add" buttons re-check (WidgetSetup.kt).
    override fun onEnabled(context: Context) { super.onEnabled(context); widgetChanges.intValue++ }
    override fun onDisabled(context: Context) { super.onDisabled(context); widgetChanges.intValue++ }
}
