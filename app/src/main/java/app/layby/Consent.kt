package app.layby

import android.webkit.WebView

/**
 * Cookie banners took the whole screen on some sites (TikTok…). This script runs in every page and frame,
 * looks for the banner's buttons (also inside TikTok's hidden "shadow" part) and presses "refuse" — or, when
 * a site only offers "accept", presses that after a few seconds so the page can be used.
 */
object Consent {
    private const val JS = """
(function(){
  if (window.__mg3consent) return; window.__mg3consent = 1;
  var REFUSE = [/^d[ée]cliner les cookies/i,/^d[ée]cliner$/i,/^tout d[ée]cliner$/i,/^tout refuser$/i,/^refuser tout$/i,/^refuser$/i,/refuser les cookies/i,/continuer sans accepter/i,/^reject all$/i,/^reject$/i,/decline optional/i,/^decline$/i,/^only necessary/i,/strictement n[ée]cessaires/i,/^n[ée]cessaires uniquement/i,/^je refuse$/i,/^non merci$/i,/^deny$/i];
  var ACCEPT = [/^tout accepter$/i,/^accepter tout$/i,/^accepter$/i,/^j'accepte$/i,/accepter et (continuer|fermer)/i,/^accept all$/i,/^accept$/i,/^allow all$/i,/^agree$/i,/^d'accord$/i];
  var IDS = ['#onetrust-reject-all-handler','#didomi-notice-disagree-button','.didomi-continue-without-agreeing','#CybotCookiebotDialogBodyButtonDecline','.fc-cta-do-not-consent','button[aria-label*="Refuser"]','button[aria-label*="Reject"]'];
  var start = Date.now();
  function buttons(root, out){
    var list = root.querySelectorAll('button,[role=button],a,input[type=button],input[type=submit]');
    for (var i=0;i<list.length;i++) out.push(list[i]);
    var all = root.querySelectorAll('*');
    for (var j=0;j<all.length;j++) if (all[j].shadowRoot) buttons(all[j].shadowRoot, out);
    return out;
  }
  function visible(b){ var r=b.getBoundingClientRect(); return r.width>0&&r.height>0; }
  function txt(b){ return ((b.innerText||b.value||b.getAttribute('aria-label')||'')+'').replace(/\s+/g,' ').trim(); }
  function tryClick(words){
    var bs = buttons(document, []);
    for (var w=0; w<words.length; w++) for (var i=0;i<bs.length;i++){
      var t = txt(bs[i]); if (t.length>60) continue;
      if (words[w].test(t) && visible(bs[i])) { bs[i].click(); return true; }
    }
    return false;
  }
  function tick(){
    try {
      for (var k=0;k<IDS.length;k++){ var e=document.querySelector(IDS[k]); if (e&&visible(e)){ e.click(); return; } }
      if (tryClick(REFUSE)) return;
      if (Date.now()-start > 3500) tryClick(ACCEPT);
    } catch(e) {}
  }
  var n = 0; var iv = setInterval(function(){ tick(); if (++n > 25) clearInterval(iv); }, 800);
})();
"""

    /** Runs the script at the start of every page and frame of this WebView (Android WebView 2020+). */
    fun install(web: WebView) {
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT))
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, JS, setOf("*"))
        } catch (e: Throwable) { DebugLog.log("Consent: $e") }
    }

    /** Fallback for old WebViews: run it once the page has loaded (main page only). */
    fun runNow(web: WebView) = web.evaluateJavascript(JS, null)
}
