package id.kilat.browser

import android.net.Uri
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream

object AdBlockInterceptor {
    private val blockedHosts = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "google-analytics.com",
        "googletagmanager.com",
        "googletagservices.com",
        "adnxs.com",
        "adsrvr.org",
        "criteo.com",
        "criteo.net",
        "outbrain.com",
        "taboola.com",
        "mgid.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "juicyads.com",
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "mixpanel.com",
        "segment.io",
        "connect.facebook.net",
        "analytics.tiktok.com",
        "amazon-adsystem.com",
        "media.net",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "casalemedia.com",
        "adform.net",
        "adsafeprotected.com",
        "moatads.com",
        "teads.tv",
        "zemanta.com",
        "revcontent.com",
        "adsterra.com",
        "highperformanceformat.com",
        "profitabledisplaynetwork.com",
        "onclickads.net",
        "bidvertiser.com"
    )

    fun isBlocked(uri: Uri?): Boolean {
        val host = uri?.host?.lowercase() ?: return false
        return blockedHosts.any { host == it || host.endsWith(".$it") }
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    /**
     * Filter kosmetik + Mode Nonton Bersih (Zero-Ad Shield):
     * 1) Sembunyikan slot banner iklan tanpa mengganggu form login.
     * 2) Otomatis klik tombol Skip & percepat segmen iklan di player web (mis. YouTube mobile web).
     * 3) Blokir redirect pop-up spam yang membajak klik.
     */
    fun injectCosmeticFilter(view: WebView?) {
        val css = """
            ins.adsbygoogle,
            iframe[src*="doubleclick"],
            iframe[src*="googlesyndication"],
            iframe[id*="google_ads"],
            div[id^="google_ads_"],
            div[id^="div-gpt-ad"],
            .ad-banner, .ad-container, .adsbox, .adsbygoogle,
            ytm-promoted-sparkles-web-renderer,
            ytm-companion-ad-renderer,
            ytd-ad-slot-renderer,
            ytd-banner-promo-renderer,
            [data-ad-slot], [data-google-query-id] {
                display: none !important;
                visibility: hidden !important;
                height: 0 !important;
                min-height: 0 !important;
            }
        """.trimIndent().replace("\n", " ")

        val js = """
            (function(){
              if (!document.getElementById('kilat-adblock-css')) {
                var s = document.createElement('style');
                s.id = 'kilat-adblock-css';
                s.textContent = '$css';
                (document.head || document.documentElement).appendChild(s);
              }
              if (!window.__kilatShieldActive) {
                window.__kilatShieldActive = true;
                // Blokir popup window otomatis
                window.open = function() { return null; };
                // Mode Nonton Bersih: auto-skip iklan video web
                if (location.hostname.includes('youtube.com')) {
                  setInterval(function(){
                    var skip = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-overlay-close-button');
                    if (skip) skip.click();
                    var player = document.querySelector('.html5-video-player');
                    var video = document.querySelector('video');
                    if (player && video && player.classList.contains('ad-showing')) {
                      video.muted = true;
                      if (isFinite(video.duration) && video.duration > 0) {
                        video.currentTime = video.duration;
                      } else {
                        video.playbackRate = 16;
                      }
                    }
                  }, 600);
                }
              }
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }
}
