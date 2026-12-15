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
 * "Shop Photo" 1x1 button: tap it and CaptureActivity takes a timestamped, geotagged
 * photo for the active shop in one tap, without opening a full camera screen. It is a
 * camera and is labelled and iconed as one; it is only "discreet" in that it needs no
 * viewfinder, the same proof-of-visit photo the shops require.
 */
class SnapWidget : GlanceAppWidget() {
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
                Image(ImageProvider(R.drawable.ic_mark), contentDescription = "Shop photo", modifier = GlanceModifier.size(22.dp))
                Text("Photo", style = TextStyle(color = ColorProvider(Color.White), fontSize = 11.sp))
            }
        }
    }
}

class SnapWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SnapWidget()
}
