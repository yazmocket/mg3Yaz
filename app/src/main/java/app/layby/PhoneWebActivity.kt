package app.layby

import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

/** Browser on the phone, used to sign in. Shares cookies with the car screen. */
class PhoneWebActivity : AppCompatActivity() {
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = intent.getStringExtra("name") ?: "CockpitYaz"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val root = FrameLayout(this)
        web = WebView(this)
        WebSetup.configure(web, applicationContext)
        WebSetup.setDesktop(web, Sites.desktopFor(intent.getStringExtra("url") ?: "", intent.getBooleanExtra("desktop", false)))
        web.webViewClient = CarHubWebClient()
        web.webChromeClient = CarHubChromeClient(
            onShow = { v, _ -> root.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) },
            onHide = { if (root.childCount > 1) root.removeViewAt(1) },
        )
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)

        if (savedInstanceState == null) WebSetup.load(web, intent.getStringExtra("url") ?: "about:blank")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
