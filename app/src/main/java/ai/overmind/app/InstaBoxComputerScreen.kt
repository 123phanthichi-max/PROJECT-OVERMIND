package ai.overmind.app

import android.graphics.Color as AndroidColor
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch

/**
 * Embedded, view-only InstaBox desktop. Input and computer-use actions remain
 * on the audited AgentToolRegistry path; this WebView never injects JavaScript.
 */
@Composable
fun InstaBoxComputerScreen(padding: androidx.compose.foundation.layout.PaddingValues) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf<InstaBoxBrowserLink?>(null) }
    var connecting by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Desktop chưa được kết nối.") }

    fun connectDesktop() {
        if (connecting) return
        scope.launch {
            connecting = true
            status = "Đang khởi động desktop và tạo luồng xem an toàn…"
            try {
                val result = InstaBoxClient.createBrowserViewLink(context)
                result.fold(
                    onSuccess = {
                        link = it
                        status = "Đã kết nối luồng desktop chỉ xem. Liên kết có thời hạn 10 phút."
                    },
                    onFailure = {
                        status = "Không thể kết nối: ${it.message ?: "lỗi không xác định"}"
                    }
                )
            } finally {
                connecting = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("INSTABOX COMPUTER", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        Text("Máy tính của OVERMIND", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Desktop Linux và Chromium chạy trên InstaBox. Đây là luồng xem chỉ đọc; agent điều khiển qua Computer-use tools có kiểm tra quyền và có thể nhận mô tả screenshot qua model vision. Visual Watch hỗ trợ tối đa 1 FPS, tối đa 180 giây mỗi lượt.",
            style = MaterialTheme.typography.bodySmall
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(status, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { connectDesktop() }, enabled = !connecting) {
                        if (connecting) CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp)
                        else Text(if (link == null) "Kết nối desktop" else "Làm mới luồng")
                    }
                    if (link != null) {
                        OutlinedButton(onClick = {
                            link = null
                            status = "Đã đóng luồng xem trên điện thoại. Desktop InstaBox vẫn có thể đang chạy."
                        }) { Text("Đóng xem") }
                    }
                }
                link?.let {
                    Text("Liên kết hết hạn: ${it.expiresAt}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        val activeLink = link
        if (activeLink == null) {
            Card(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.Center) {
                    Text("Chưa có hình ảnh desktop", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Nhấn Kết nối desktop. OVERMIND sẽ khởi động InstaBox nếu cần và tạo liên kết xem tạm thời.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        } else {
            val host = android.net.Uri.parse(activeLink.url).host
            val webView = remember(activeLink.url) {
                WebView(context).apply {
                    setBackgroundColor(AndroidColor.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.mediaPlaybackRequiresUserGesture = false
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val uri = request.url
                            return uri.scheme != "https" || uri.host != host
                        }
                    }
                    loadUrl(activeLink.url)
                }
            }
            DisposableEffect(webView) {
                onDispose {
                    webView.stopLoading()
                    webView.destroy()
                }
            }
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        }

        Text(
            "Quyền điều khiển chuột/bàn phím không được cấp cho WebView. Các thao tác agent vẫn đi qua danh sách công cụ, allowlist, Permission Center và bước xác minh.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
