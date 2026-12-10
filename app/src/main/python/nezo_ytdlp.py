"""
Nezo 的 yt-dlp 调用入口（Chaquopy 内嵌 Python 3.12）。

设计要点：
- **抖音不走这里**：抖音仍用 Kotlin 原生解析（`DouyinPlatformResolver`）。
- 其他平台默认走 yt-dlp：把 URL 解析成可下载的直链列表。
- Cookie 由 Kotlin 侧归一化后通过 `cookie_path` 传入（Netscape 格式文件），
  本模块不负责解析 Cookie 格式。
- 统一返回 JSON 字符串，Kotlin 侧用 Gson 解析；任何异常都转成 `ok=false`，
  绝不向 Kotlin 抛 Python 异常（会带崩进程）。
"""

import json
import os
import sys
import traceback

# yt-dlp 目录与本文件同级，保证 import 稳定
_HERE = os.path.dirname(os.path.abspath(__file__))
if _HERE not in sys.path:
    sys.path.insert(0, _HERE)


def _fail(code, message, detail=""):
    return json.dumps(
        {"ok": False, "code": code, "message": message, "detail": detail},
        ensure_ascii=False,
    )


def version():
    """返回内嵌 yt-dlp 版本，供设置页显示。"""
    try:
        from yt_dlp.version import __version__

        return json.dumps({"ok": True, "version": __version__})
    except Exception as exc:  # noqa: BLE001
        return _fail("import_failed", "yt-dlp 加载失败", str(exc))


def probe(url, cookie_path="", cookies_from_browser=""):
    """
    只解析不下载：返回标题 / 作者 / 缩略图 / 可用格式。

    参数：
      url                  作品链接
      cookie_path          Netscape 格式 Cookie 文件绝对路径（可为空）
      cookies_from_browser 预留（Android 上不支持，始终忽略）
    """
    try:
        import yt_dlp

        opts = {
            "quiet": True,
            "no_warnings": True,
            "skip_download": True,
            "noplaylist": True,
            # 不指定 format：让 info["formats"] 返回全部可选流。
            # 指定 "best" 时 yt-dlp 只会挑一条，B站 1080p+ 属于 DASH 分离流，
            # 容易被选成「已合并的 720p 游客画质」。
            "format": None,
            # 移动端网络波动大：给足超时，但不无限等
            "socket_timeout": 20,
            "retries": 2,
            "extractor_retries": 2,
        }
        if cookie_path and os.path.isfile(cookie_path):
            opts["cookiefile"] = cookie_path

        # B站必须用**桌面 UA**：用移动 UA 会被 302 到 m.bilibili.com，
        # yt-dlp 的 BiliBili 专用解析器不认该域名，会降级到 generic 解析器，
        # 结果 formats=[] 且 ext=html（表现为「只有 720p 甚至无直链」）。
        opts["http_headers"] = {
            "User-Agent": (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            ),
        }
        if "bilibili.com" in url or "b23.tv" in url:
            opts["http_headers"]["Referer"] = "https://www.bilibili.com/"

        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False)
            if info is None:
                return _fail("no_info", "解析不到作品信息")

            # 额外解析一条「视频+音频」合并后的直链。
            # B站 1080p 是 DASH 分离流（vcodec 有值、acodec=none），
            # 直接下视频流会没有声音，所以这里单独取合并格式。
            merged_url = ""
            merged_ext = ""
            try:
                merged_opts = dict(opts)
                merged_opts["format"] = "bestvideo*+bestaudio/best"
                with yt_dlp.YoutubeDL(merged_opts) as ydl2:
                    minfo = ydl2.extract_info(url, download=False)
                    rf = minfo.get("requested_formats") or []
                    if rf:
                        # 分离流：分别给出视频/音频地址，Kotlin 侧可提示用户
                        merged_url = rf[0].get("url") or ""
                        merged_ext = rf[0].get("ext") or ""
                    else:
                        merged_url = minfo.get("url") or ""
                        merged_ext = minfo.get("ext") or ""
            except Exception:
                pass

            # 取直链：优先 requested_downloads，其次 url
            formats = []
            for fmt in (info.get("formats") or []):
                if not fmt.get("url"):
                    continue
                formats.append(
                    {
                        "formatId": str(fmt.get("format_id") or ""),
                        "ext": fmt.get("ext") or "",
                        "width": fmt.get("width") or 0,
                        "height": fmt.get("height") or 0,
                        "vcodec": fmt.get("vcodec") or "",
                        "acodec": fmt.get("acodec") or "",
                        # filesize 常为空；filesize_approx 是 yt-dlp 的估算值，两者都带上
                        "filesize": fmt.get("filesize") or 0,
                        "filesizeApprox": fmt.get("filesize_approx") or 0,
                        # 总码率（kbps），用来在两者都缺失时按 时长×码率 估算体积
                        "tbr": fmt.get("tbr") or 0,
                        "url": fmt.get("url"),
                    }
                )

            return json.dumps(
                {
                    "ok": True,
                    "id": str(info.get("id") or ""),
                    "title": info.get("title") or "",
                    "uploader": info.get("uploader") or info.get("channel") or "",
                    "thumbnail": info.get("thumbnail") or "",
                    "duration": info.get("duration") or 0,
                    "extractor": info.get("extractor_key") or info.get("extractor") or "",
                    "webpageUrl": info.get("webpage_url") or url,
                    "directUrl": merged_url or (info.get("url") or ""),
                    "ext": info.get("ext") or "",
                    "formats": formats,
                },
                ensure_ascii=False,
            )
    except Exception as exc:  # noqa: BLE001
        return _classify(exc)


def _classify(exc):
    """把 yt-dlp 的异常翻译成可行动的错误码，便于 UI 给出明确提示。"""
    name = type(exc).__name__
    text = str(exc)
    low = text.lower()
    detail = traceback.format_exc()[-1200:]

    if "sign in" in low or "login" in low or "cookies" in low or "private" in low:
        return _fail("cookie_required", "该作品需要登录，请配置对应站点的 Cookie", detail)
    if "unavailable" in low or "not available" in low or "removed" in low:
        return _fail("unavailable", "作品不可用（可能已删除或地区限制）", detail)
    if "unsupported url" in low:
        return _fail("unsupported", "yt-dlp 不支持该链接", detail)
    if "timeout" in low or "timed out" in low:
        return _fail("timeout", "解析超时，请检查网络后重试", detail)
    if "geo" in low and "restrict" in low:
        return _fail("geo_blocked", "该作品有地区限制", detail)
    if "nsig" in low or "decrypt" in low:
        return _fail("signature_failed", "签名解析失败，可能需要更新 yt-dlp 或配置 Cookie", detail)
    return _fail("parse_failed", f"{name}: {text[:200]}", detail)


def download(url, out_dir, cookie_path="", filename_hint=""):
    """下载到指定目录（供后台下载使用）。返回实际文件路径列表。"""
    try:
        import yt_dlp

        os.makedirs(out_dir, exist_ok=True)
        opts = {
            "quiet": True,
            "no_warnings": True,
            "noplaylist": True,
            "outtmpl": os.path.join(out_dir, (filename_hint or "%(title).80s") + ".%(ext)s"),
            "socket_timeout": 30,
            "retries": 3,
        }
        if cookie_path and os.path.isfile(cookie_path):
            opts["cookiefile"] = cookie_path

        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=True)
            paths = []
            for item in (info.get("requested_downloads") or []):
                p = item.get("filepath")
                if p and os.path.isfile(p):
                    paths.append(p)
            if not paths:
                guess = ydl.prepare_filename(info)
                if os.path.isfile(guess):
                    paths.append(guess)
            return json.dumps({"ok": True, "files": paths}, ensure_ascii=False)
    except Exception as exc:  # noqa: BLE001
        return _classify(exc)


def download_merged(url, out_dir, cookie_path="", filename_hint=""):
    """
    下载**音视频合并后**的 mp4（B站 1080p+ 是 DASH 分离流，单取视频轨会没有声音）。

    与 [download] 的区别：这里让 yt-dlp 自己处理 merge（需要 ffmpeg）。
    Android 上没有 ffmpeg，所以退化为「先分别下载视频/音频，再返回两个路径」，
    由 Kotlin 侧决定后续处理。
    """
    try:
        import yt_dlp

        os.makedirs(out_dir, exist_ok=True)
        opts = {
            "quiet": True,
            "no_warnings": True,
            "noplaylist": True,
            "outtmpl": os.path.join(out_dir, (filename_hint or "%(title).80s") + ".%(ext)s"),
            "socket_timeout": 30,
            "retries": 3,
            "format": "bestvideo*+bestaudio/best",
        }
        if cookie_path and os.path.isfile(cookie_path):
            opts["cookiefile"] = cookie_path
        opts["http_headers"] = {
            "User-Agent": (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            ),
        }
        if "bilibili.com" in url or "b23.tv" in url:
            opts["http_headers"]["Referer"] = "https://www.bilibili.com/"

        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=True)
            paths = []
            for item in (info.get("requested_downloads") or []):
                p = item.get("filepath")
                if p and os.path.isfile(p):
                    paths.append(p)
            if not paths:
                guess = ydl.prepare_filename(info)
                if os.path.isfile(guess):
                    paths.append(guess)
            return json.dumps({"ok": True, "files": paths, "merged": len(paths) == 1},
                              ensure_ascii=False)
    except Exception as exc:  # noqa: BLE001
        return _classify(exc)


def video_audio_urls(url, cookie_path=""):
    """
    分别返回**视频轨**与**音频轨**直链（B站 DASH 分离流）。

    Kotlin 侧拿到后可以：分别下载 → 用 MediaMuxer 合并。
    """
    try:
        import yt_dlp

        opts = {
            "quiet": True,
            "no_warnings": True,
            "skip_download": True,
            "noplaylist": True,
            "format": "bestvideo*+bestaudio/best",
            "socket_timeout": 25,
        }
        if cookie_path and os.path.isfile(cookie_path):
            opts["cookiefile"] = cookie_path
        opts["http_headers"] = {
            "User-Agent": (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            ),
        }
        if "bilibili.com" in url or "b23.tv" in url:
            opts["http_headers"]["Referer"] = "https://www.bilibili.com/"

        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False)
            rf = info.get("requested_formats") or []
            video_url = ""
            audio_url = ""
            for f in rf:
                vcodec = (f.get("vcodec") or "none")
                acodec = (f.get("acodec") or "none")
                if vcodec != "none" and not video_url:
                    video_url = f.get("url") or ""
                if acodec != "none" and not audio_url:
                    audio_url = f.get("url") or ""
            if not video_url:
                video_url = info.get("url") or ""
            return json.dumps(
                {"ok": True, "videoUrl": video_url, "audioUrl": audio_url},
                ensure_ascii=False,
            )
    except Exception as exc:  # noqa: BLE001
        return _classify(exc)


_SITES_CACHE = None


def list_sites():
    """
    返回 yt-dlp 支持的全部站点（人类可读名），供设置页展示。

    去重、过滤掉内部/子站点（如 `youtube:clip`），只保留顶层站点名。
    结果缓存，首次调用约 100~200ms。
    """
    global _SITES_CACHE
    if _SITES_CACHE is not None:
        return json.dumps({"ok": True, "sites": _SITES_CACHE, "count": len(_SITES_CACHE)},
                          ensure_ascii=False)
    try:
        import yt_dlp

        names = set()
        for ie in yt_dlp.extractor.gen_extractors():
            if not getattr(ie, "_WORKING", True):
                continue
            name = (getattr(ie, "IE_DESC", None) or ie.IE_NAME or "").strip()
            if not name:
                continue
            # 去掉「站点:子站」形式的子条目，只留主站
            if ":" in name:
                continue
            names.add(name)

        _SITES_CACHE = sorted(names, key=lambda x: x.lower())
        return json.dumps({"ok": True, "sites": _SITES_CACHE, "count": len(_SITES_CACHE)},
                          ensure_ascii=False)
    except Exception as exc:  # noqa: BLE001
        return _fail("list_failed", "读取站点列表失败", str(exc))


def match_site(url):
    """
    让 yt-dlp 自己判断这个 URL 属于哪个站点。

    返回 `{"ok": true, "name": "YouTube", "ie": "youtube"}`；
    不支持时 `ok=false`（Kotlin 侧据此给出「暂不支持该链接」）。
    """
    try:
        import yt_dlp

        for ie in yt_dlp.extractor.gen_extractors():
            try:
                if ie.suitable(url):
                    name = (getattr(ie, "IE_DESC", None) or ie.IE_NAME or "").strip()
                    return json.dumps(
                        {"ok": True, "name": name, "ie": ie.IE_NAME or ""},
                        ensure_ascii=False,
                    )
            except Exception:
                continue
        return _fail("unsupported", "yt-dlp 不支持该链接")
    except Exception as exc:  # noqa: BLE001
        return _fail("match_failed", "匹配站点失败", str(exc))
