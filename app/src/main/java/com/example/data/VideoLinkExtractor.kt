package com.example.data

import android.net.Uri
import org.json.JSONObject
import java.util.Locale

enum class LinkCategory {
    LOCAL_MEDIA,
    DIRECT_STREAM,
    MJPEG_STREAM,
    WEB_PAGE,
    INVALID
}

object VideoLinkExtractor {

    private val allowedSchemes = setOf(
        "http", "https", "rtmp", "rtmps", "rtsp", "srt", "content", "file", "android.resource"
    )

    private val directProtocolSchemes = setOf("rtmp", "rtmps", "rtsp", "srt")

    private val directMediaExtensions = listOf(
        ".m3u8", ".mpd", ".mp4", ".flv", ".webm", ".mkv", ".mov", ".ts", ".m4v",
        ".m4a", ".mp3", ".aac", ".ogg", ".opus", ".wav", ".pls", ".m3u", ".asx"
    )

    private val radioStreamKeywords = listOf(
        "zeno.fm", "icecast", "shoutcast", "internet-radio", "radioparadise",
        "tunein", "/listen", ";stream.mp3", "stream.mp3"
    )

    private val mjpegPathIndicators = listOf(
        "mjpg", "mjpeg", "videofeed", "nphmotionjpeg", "axis-cgi/mjpg",
        "cgi-bin/mjpg", "video.cgi", "mjpg/video", "multipart/x-mixed-replace"
    )

    private val ignoredAssetExtensions = listOf(
        ".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".svg", ".webp",
        ".woff", ".woff2", ".ttf", ".ico", ".json", ".xml", ".map"
    )

    private val adOrTrackerHostTokens = listOf(
        "doubleclick.net", "googlesyndication.com", "google-analytics.com",
        "googletagmanager.com", "facebook.net", "adnxs.com", "taboola.com",
        "outbrain.com", "scorecardresearch.com"
    )

    fun extractFirstUrlFromText(rawText: String): String {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return ""
        val match = Regex("""(https?|rtsp|rtmps?|srt|content|file)://\S+""", RegexOption.IGNORE_CASE)
            .find(trimmed)
        return (match?.value ?: trimmed).trimEnd(',', '.', ';', ')', ']')
    }

    fun isSafeUrl(rawUrl: String?): Boolean {
        val url = rawUrl?.trim().orEmpty()
        if (url.isEmpty()) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (scheme !in allowedSchemes) return false
        if (scheme == "file") {
            val path = uri.path.orEmpty()
            if (path.startsWith("/data/") || path.startsWith("/system/")) return false
        }
        return true
    }

    fun classifyUrl(rawUrl: String?): LinkCategory {
        val url = rawUrl?.trim().orEmpty()
        if (!isSafeUrl(url)) return LinkCategory.INVALID
        val lower = url.lowercase(Locale.US)
        val scheme = Uri.parse(url).scheme?.lowercase(Locale.US).orEmpty()

        if (scheme == "content" || scheme == "file" || scheme == "android.resource") {
            return LinkCategory.LOCAL_MEDIA
        }
        if (scheme in directProtocolSchemes) {
            return LinkCategory.DIRECT_STREAM
        }

        val parsedUri = runCatching { Uri.parse(url) }.getOrNull()
        val port = parsedUri?.port ?: -1
        val path = parsedUri?.path?.lowercase(Locale.US).orEmpty()
        val pathAndQuery = parsedUri?.let { u ->
            (u.path.orEmpty() + "?" + u.query.orEmpty()).lowercase(Locale.US)
        }.orEmpty()

        if (mjpegPathIndicators.any { lower.contains(it) }) {
            return LinkCategory.MJPEG_STREAM
        }

        val isRadioPort = port in setOf(8000, 8002, 8004, 8006, 8008, 8080, 8443, 9000, 9002)
        val hasRadioKeyword = radioStreamKeywords.any { lower.contains(it) }

        if (directMediaExtensions.any { ext ->
                pathAndQuery.contains("$ext?") ||
                    pathAndQuery.endsWith(ext) ||
                    pathAndQuery.contains("$ext&") ||
                    lower.endsWith(ext)
            } ||
            lower.contains("format=m3u8") ||
            lower.contains("format=mpd") ||
            lower.contains("mime=video/") ||
            lower.contains("mime=audio/") ||
            hasRadioKeyword ||
            (isRadioPort && (path.isEmpty() || path == "/" || path.contains("stream") || path.contains("live") || path.contains("radio")))
        ) {
            return LinkCategory.DIRECT_STREAM
        }

        return LinkCategory.WEB_PAGE
    }

    /**
     * Scores intercepted network requests inside WebView. Returns > 0 if the URL is a likely playable
     * video stream, with higher scores for adaptive HLS/DASH manifests and MP4 video streams.
     */
    fun scoreNetworkMediaCandidate(url: String?, mimeType: String? = null): Int {
        if (url.isNullOrBlank() || !isSafeUrl(url)) return 0
        val lower = url.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return 0
        if (adOrTrackerHostTokens.any { lower.contains(it) }) return 0

        val pathOnly = lower.substringBefore('?').substringBefore('#')
        val cleanMime = mimeType?.lowercase(Locale.US).orEmpty()

        if (mjpegPathIndicators.any { lower.contains(it) } || cleanMime.contains("multipart/x-mixed-replace")) {
            return 90
        }
        if (pathOnly.endsWith(".m3u8") || lower.contains(".m3u8?") || cleanMime.contains("mpegurl")) {
            return 120
        }
        if (pathOnly.endsWith(".mpd") || lower.contains(".mpd?") || cleanMime.contains("dash+xml")) {
            return 115
        }
        if (pathOnly.endsWith(".mp4") || pathOnly.endsWith(".flv") || pathOnly.endsWith(".webm") ||
            lower.contains(".mp4?") || cleanMime.startsWith("video/")
        ) {
            // Avoid tiny ad/preview bumper clips if possible, still high priority
            return if (lower.contains("segment") || lower.contains("chunk") || pathOnly.endsWith(".ts")) 25 else 100
        }
        if (ignoredAssetExtensions.any { pathOnly.endsWith(it) }) {
            return 0
        }
        return 0
    }

    fun encodeHeaders(headers: Map<String, String>): String {
        val obj = JSONObject()
        headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) obj.put(k, v)
        }
        return obj.toString()
    }

    fun decodeHeaders(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(json)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    /**
     * JS hook injected at page start to sniff dynamically loaded HLS/DASH/MP4/MJPEG URLs via fetch/XHR/WebSocket.
     */
    fun buildNetworkHookJs(): String = """
        (function() {
            if (window.__obsNetworkHooked) return;
            window.__obsNetworkHooked = true;
            var notify = function(url) {
                try {
                    if (typeof url === 'string' && url.length > 8 && window.ObsLinkBridge && window.ObsLinkBridge.onSniffedMediaUrl) {
                        window.ObsLinkBridge.onSniffedMediaUrl(url);
                    }
                } catch (e) {}
            };
            var origFetch = window.fetch;
            if (origFetch) {
                window.fetch = function(input, init) {
                    try {
                        var u = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                        notify(u);
                    } catch (e) {}
                    return origFetch.apply(this, arguments);
                };
            }
            var origOpen = XMLHttpRequest.prototype.open;
            XMLHttpRequest.prototype.open = function(method, url) {
                try { notify(url); } catch (e) {}
                return origOpen.apply(this, arguments);
            };
            var OrigWS = window.WebSocket;
            if (OrigWS) {
                window.WebSocket = function(url, protocols) {
                    try { notify(url); } catch (e) {}
                    return protocols ? new OrigWS(url, protocols) : new OrigWS(url);
                };
                window.WebSocket.prototype = OrigWS.prototype;
            }
        })();
    """.trimIndent()

    /**
     * Finds the best video / MJPEG <img> / <canvas> / WebRTC element across document, Shadow DOM, and
     * same-origin iframes, auto-clicks play/start/join controls, hides all surrounding page chrome/ads,
     * and forces the isolated video to fill 100vw x 100vh cleanly.
     */
    fun buildIsolationAndAutoPlayJs(
        savedSelector: String?,
        savedIframePath: String?,
        shouldMute: Boolean
    ): String {
        val escapedSelector = JSONObject.quote(savedSelector ?: "")
        val escapedIframePath = JSONObject.quote(savedIframePath ?: "")
        val muteLiteral = if (shouldMute) "true" else "false"

        return """
        (function() {
            var savedSel = $escapedSelector;
            var savedIframe = $escapedIframePath;
            var wantMute = $muteLiteral;

            function collectRoots(doc, pathPrefix, out) {
                if (!doc) return;
                out.push({ doc: doc, path: pathPrefix });
                try {
                    var frames = doc.querySelectorAll('iframe');
                    for (var i = 0; i < frames.length; i++) {
                        var fr = frames[i];
                        try {
                            var subDoc = fr.contentDocument || (fr.contentWindow && fr.contentWindow.document);
                            if (subDoc) {
                                collectRoots(subDoc, pathPrefix ? (pathPrefix + ',' + i) : String(i), out);
                            } else if (fr.src && /^https?:/i.test(fr.src)) {
                                var r = fr.getBoundingClientRect();
                                if (r.width >= 140 && r.height >= 90 && window.ObsLinkBridge && window.ObsLinkBridge.onCrossOriginIframe) {
                                    window.ObsLinkBridge.onCrossOriginIframe(fr.src);
                                }
                            }
                        } catch (crossErr) {
                            if (fr.src && /^https?:/i.test(fr.src) && window.ObsLinkBridge && window.ObsLinkBridge.onCrossOriginIframe) {
                                var rr = fr.getBoundingClientRect();
                                if (rr.width >= 140 && rr.height >= 90) {
                                    window.ObsLinkBridge.onCrossOriginIframe(fr.src);
                                }
                            }
                        }
                    }
                } catch (e) {}
            }

            function collectShadowElements(root, selector) {
                var list = [];
                try {
                    var direct = root.querySelectorAll(selector);
                    for (var i = 0; i < direct.length; i++) list.push(direct[i]);
                    var all = root.querySelectorAll('*');
                    for (var j = 0; j < all.length; j++) {
                        if (all[j].shadowRoot) {
                            var nested = collectShadowElements(all[j].shadowRoot, selector);
                            for (var k = 0; k < nested.length; k++) list.push(nested[k]);
                        }
                    }
                } catch (e) {}
                return list;
            }

            function autoClickPlayButtons(doc) {
                try {
                    var selectors = [
                        '.vjs-big-play-button',
                        '.ytp-large-play-button',
                        '.jw-icon-display',
                        '.plyr__control--overlaid',
                        '[aria-label*="play" i]',
                        '[aria-label*="start" i]',
                        '[aria-label*="join" i]',
                        'button[class*="play" i]',
                        'div[class*="play-button" i]',
                        'button'
                    ];
                    for (var s = 0; s < selectors.length; s++) {
                        var btns = doc.querySelectorAll(selectors[s]);
                        for (var b = 0; b < btns.length; b++) {
                            var el = btns[b];
                            if (el.dataset && el.dataset.obsClicked) continue;
                            var txt = (el.innerText || el.getAttribute('aria-label') || '').toLowerCase();
                            var isSpecific = s < selectors.length - 1;
                            var matchesKeyword = /\b(play|start|watch|live|join|unmute|continue|enter)\b/.test(txt);
                            if (isSpecific || matchesKeyword) {
                                var rect = el.getBoundingClientRect();
                                if (rect.width > 12 && rect.height > 12 && rect.width < window.innerWidth * 0.95) {
                                    if (el.dataset) el.dataset.obsClicked = '1';
                                    try { el.click(); } catch (ce) {}
                                }
                            }
                        }
                    }
                } catch (e) {}
            }

            var roots = [];
            collectRoots(document, '', roots);

            var target = null;
            var targetDoc = document;

            if (savedSel && savedSel.length > 0) {
                for (var rIdx = 0; rIdx < roots.length; rIdx++) {
                    if (!savedIframe || roots[rIdx].path === savedIframe) {
                        var found = roots[rIdx].doc.querySelector(savedSel);
                        if (found) {
                            target = found;
                            targetDoc = roots[rIdx].doc;
                            break;
                        }
                    }
                }
            }

            if (!target) {
                var bestScore = -1;
                for (var r = 0; r < roots.length; r++) {
                    var d = roots[r].doc;
                    autoClickPlayButtons(d);
                    var candidates = collectShadowElements(d, 'video, canvas, img');
                    for (var c = 0; c < candidates.length; c++) {
                        var el = candidates[c];
                        var rect = el.getBoundingClientRect();
                        var area = Math.max(0, rect.width) * Math.max(0, rect.height);
                        var tag = el.tagName ? el.tagName.toLowerCase() : '';
                        var src = (el.currentSrc || el.src || '').toLowerCase();

                        if (tag === 'img') {
                            var looksLikeStream = src.indexOf('mjpg') !== -1 ||
                                src.indexOf('mjpeg') !== -1 ||
                                src.indexOf('cam') !== -1 ||
                                src.indexOf('live') !== -1 ||
                                src.indexOf('stream') !== -1 ||
                                src.indexOf('feed') !== -1 ||
                                src.indexOf('snap') !== -1 ||
                                area > 40000;
                            if (!looksLikeStream) continue;
                        }
                        if (tag === 'canvas' && (rect.width < 120 || rect.height < 80)) continue;

                        var score = area;
                        if (tag === 'video') {
                            score += 500000;
                            if (!el.paused && el.readyState >= 2) score += 400000;
                            if (el.srcObject) score += 300000;
                            if ((el.videoWidth || 0) > 0) score += 200000;
                        } else if (tag === 'canvas') {
                            score += 120000;
                        } else if (tag === 'img') {
                            score += 90000;
                        }

                        if (score > bestScore) {
                            bestScore = score;
                            target = el;
                            targetDoc = d;
                        }
                    }
                }
            }

            // Detect login/paywall or DRM error hints
            var bodyText = '';
            try { bodyText = (document.body && document.body.innerText || '').toLowerCase(); } catch (e) {}
            var needsLogin = !target && /\b(sign in|log in|login required|password|authenticate)\b/.test(bodyText);

            if (!target) {
                if (window.ObsLinkBridge && window.ObsLinkBridge.onElementMetrics) {
                    window.ObsLinkBridge.onElementMetrics(0, 0, false, needsLogin, false, '');
                }
                return;
            }

            // Ensure target document and its parents render cleanly without page chrome/ads
            try {
                var styleId = '__obs_isolate_style__';
                var stEl = targetDoc.getElementById(styleId);
                if (!stEl) {
                    stEl = targetDoc.createElement('style');
                    stEl.id = styleId;
                    stEl.textContent =
                        'html, body { margin:0 !important; padding:0 !important; width:100vw !important; height:100vh !important; background:#000 !important; overflow:hidden !important; }' +
                        '.obs-isolated-target { position:fixed !important; inset:0 !important; top:0 !important; left:0 !important; right:0 !important; bottom:0 !important; width:100vw !important; height:100vh !important; max-width:100vw !important; max-height:100vh !important; object-fit:contain !important; background:#000 !important; z-index:2147483647 !important; visibility:visible !important; opacity:1 !important; display:block !important; }' +
                        '.obs-isolated-hidden { visibility:hidden !important; opacity:0 !important; pointer-events:none !important; }';
                    (targetDoc.head || targetDoc.documentElement).appendChild(stEl);
                }

                target.classList.add('obs-isolated-target');
                target.classList.remove('obs-isolated-hidden');

                // Hide non-ancestor siblings in targetDoc
                var cur = target;
                while (cur && cur.parentElement) {
                    var parent = cur.parentElement;
                    parent.style.setProperty('visibility', 'visible', 'important');
                    parent.style.setProperty('opacity', '1', 'important');
                    parent.style.setProperty('overflow', 'visible', 'important');
                    var children = parent.children;
                    for (var ch = 0; ch < children.length; ch++) {
                        if (children[ch] !== cur && children[ch].tagName !== 'STYLE' && children[ch].tagName !== 'SCRIPT') {
                            children[ch].classList.add('obs-isolated-hidden');
                        }
                    }
                    cur = parent;
                }

                // If target lives inside same-origin iframe, maximize that iframe chain in root document too
                var win = targetDoc.defaultView;
                while (win && win !== window && win.frameElement) {
                    var frEl = win.frameElement;
                    var frDoc = frEl.ownerDocument;
                    var fStyle = frDoc.getElementById(styleId);
                    if (!fStyle) {
                        fStyle = frDoc.createElement('style');
                        fStyle.id = styleId;
                        fStyle.textContent =
                            'html, body { margin:0 !important; padding:0 !important; background:#000 !important; overflow:hidden !important; }' +
                            '.obs-isolated-target { position:fixed !important; inset:0 !important; width:100vw !important; height:100vh !important; border:0 !important; z-index:2147483647 !important; visibility:visible !important; }' +
                            '.obs-isolated-hidden { visibility:hidden !important; opacity:0 !important; }';
                        (frDoc.head || frDoc.documentElement).appendChild(fStyle);
                    }
                    frEl.classList.add('obs-isolated-target');
                    var p = frEl;
                    while (p && p.parentElement) {
                        var par = p.parentElement;
                        for (var k = 0; k < par.children.length; k++) {
                            if (par.children[k] !== p && par.children[k].tagName !== 'STYLE') {
                                par.children[k].classList.add('obs-isolated-hidden');
                            }
                        }
                        p = par;
                    }
                    win = frDoc.defaultView;
                }
            } catch (styleErr) {}

            var w = 0, h = 0, advancing = false, drm = false, srcUrl = '';
            try {
                var tag = target.tagName ? target.tagName.toLowerCase() : '';
                if (tag === 'video') {
                    target.controls = false;
                    target.removeAttribute('controls');
                    target.muted = wantMute;
                    target.playsInline = true;
                    target.setAttribute('playsinline', '');
                    if (target.paused) {
                        try { target.play().catch(function(){}); } catch (pe) {}
                    }
                    w = target.videoWidth || Math.round(target.clientWidth || 0);
                    h = target.videoHeight || Math.round(target.clientHeight || 0);
                    srcUrl = target.currentSrc || target.src || '';
                    if (srcUrl && window.ObsLinkBridge && window.ObsLinkBridge.onSniffedMediaUrl) {
                        window.ObsLinkBridge.onSniffedMediaUrl(srcUrl);
                    }
                    var prevT = window.__obsLastVideoTime || -1;
                    var curT = target.currentTime || 0;
                    var prevFrames = window.__obsLastDecodedFrames || -1;
                    var curFrames = target.webkitDecodedFrameCount || 0;
                    advancing = (!target.paused && target.readyState >= 2) ||
                        (curT > prevT + 0.001) ||
                        (curFrames > prevFrames);
                    window.__obsLastVideoTime = curT;
                    window.__obsLastDecodedFrames = curFrames;
                    drm = !!(target.mediaKeys) || (target.error && target.error.code === 4 && bodyText.indexOf('drm') !== -1);
                } else if (tag === 'img') {
                    w = target.naturalWidth || Math.round(target.clientWidth || 0);
                    h = target.naturalHeight || Math.round(target.clientHeight || 0);
                    srcUrl = target.currentSrc || target.src || '';
                    advancing = target.complete && w > 0;
                } else if (tag === 'canvas') {
                    w = target.width || Math.round(target.clientWidth || 0);
                    h = target.height || Math.round(target.clientHeight || 0);
                    advancing = w > 0 && h > 0;
                }
            } catch (mErr) {}

            if (window.ObsLinkBridge && window.ObsLinkBridge.onElementMetrics) {
                window.ObsLinkBridge.onElementMetrics(w, h, advancing, needsLogin, drm, srcUrl);
            }
        })();
        """.trimIndent()
    }

    /**
     * Installs an interactive one-tap picker in WebView so the user can tap any video/cam/canvas
     * element once and store its CSS selector + iframe path.
     */
    fun buildInteractivePickerJs(): String = """
        (function() {
            if (window.__obsPickerInstalled) return;
            window.__obsPickerInstalled = true;

            function buildSelector(el) {
                if (!el || !el.tagName) return '';
                if (el.id) return '#' + CSS.escape(el.id);
                var parts = [];
                var cur = el;
                while (cur && cur.nodeType === 1 && cur.tagName.toLowerCase() !== 'html') {
                    var sel = cur.tagName.toLowerCase();
                    if (cur.id) {
                        sel = '#' + CSS.escape(cur.id);
                        parts.unshift(sel);
                        break;
                    }
                    var sib = cur, nth = 1;
                    while ((sib = sib.previousElementSibling) != null) {
                        if (sib.tagName === cur.tagName) nth++;
                    }
                    sel += ':nth-of-type(' + nth + ')';
                    parts.unshift(sel);
                    cur = cur.parentElement;
                }
                return parts.join(' > ');
            }

            function attachToDoc(doc, iframePath) {
                doc.addEventListener('click', function(ev) {
                    ev.preventDefault();
                    ev.stopPropagation();
                    var el = ev.target;
                    if (el && el.querySelector) {
                        var innerMedia = el.querySelector('video, canvas, img');
                        if (innerMedia) el = innerMedia;
                    }
                    if (el && el.closest) {
                        var mediaParent = el.closest('video, canvas, img');
                        if (mediaParent) el = mediaParent;
                    }
                    var selector = buildSelector(el);
                    try {
                        el.style.outline = '4px solid #00E5FF';
                    } catch (e) {}
                    if (window.ObsLinkBridge && window.ObsLinkBridge.onElementPicked) {
                        window.ObsLinkBridge.onElementPicked(selector, iframePath || '');
                    }
                }, true);
            }

            attachToDoc(document, '');
            var iframes = document.querySelectorAll('iframe');
            for (var i = 0; i < iframes.length; i++) {
                try {
                    var sub = iframes[i].contentDocument || (iframes[i].contentWindow && iframes[i].contentWindow.document);
                    if (sub) attachToDoc(sub, String(i));
                } catch (e) {}
            }
        })();
    """.trimIndent()
}
