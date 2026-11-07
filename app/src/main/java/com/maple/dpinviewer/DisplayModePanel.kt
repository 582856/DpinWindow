package com.maple.dpinviewer

import android.content.Context
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.function.Consumer
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme

class DisplayModePanel(
    context: Context,
    private val onMode: Consumer<Boolean>,
    private val onDismiss: Runnable
) : FrameLayout(context) {
    private var stretch by mutableStateOf(false)

    init {
        val compose = ComposeView(context)
        compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        compose.setContent {
            MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Card(
                    modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(10.dp),
                    insideMargin = PaddingValues(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("显示模式", fontSize = 17.sp)
                            Button(onClick = { onDismiss.run() }) { Text("收起") }
                        }
                        Button(onClick = {
                            stretch = false
                            onMode.accept(false)
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (!stretch) "✓ 默认" else "默认")
                        }
                        Button(onClick = {
                            stretch = true
                            onMode.accept(true)
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (stretch) "✓ 铺满" else "铺满")
                        }
                        Text("铺满会拉伸 DP 画面以填满显示区域", fontSize = 12.sp)
                    }
                }
            }
        }
        addView(compose, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun showStretch(value: Boolean) {
        stretch = value
    }
}
