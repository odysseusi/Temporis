"""xiaomusic 管理界面反向代理：把 /xm/* 映射到容器内 127.0.0.1:58091/*。

目的：xiaomusic 作为内化子进程继续独占 58091（故障隔离），但对用户暴露
同源的 /xm/ 入口，外部只需 8899 一个端口。

关键点：
- xiaomusic 前端大量使用根路径（/static/、fetch('/musiclist')）；嵌入到 /xm/
  后这些请求会打到主服务根路径而 404，因此对文本响应做路径重写，统一加 /xm 前缀。
- 音频流 /music/*、图片等二进制原样透传，不改写内容。
- 用 urllib 同步请求 + asyncio.to_thread，避免阻塞主事件循环，也不新增第三方依赖。
"""
import asyncio
import os
import re
import urllib.error
import urllib.request
from typing import Tuple

from fastapi import APIRouter, Request, Response

_UPSTREAM = os.environ.get("XIAOMUSIC_BASE", "http://127.0.0.1:58091").rstrip("/")
_PREFIX = "/xm"
_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

_SKIP_HEADERS = {
    "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "te", "trailers", "transfer-encoding", "upgrade", "content-length",
    "content-encoding",
}

# 引号后紧跟的根路径（单斜杠，且不是 // 协议相对、不是已重写的 /xm/）。
# 覆盖 fetch('/musiclist')、src="/static/x.png"、href="/"、url:'/playurl' 等。
_ROOT_PATH_RE = re.compile(r"(['\"`])/(?![/])(?!xm/)")

_TEXT_TYPES = ("text/html", "text/javascript", "application/javascript",
               "application/json", "text/css", "application/xml", "text/xml")


def _rewrite(text: str) -> str:
    """给 xiaomusic 前端响应里的根路径引用加 /xm 前缀。"""
    return _ROOT_PATH_RE.sub(lambda m: f"{m.group(1)}{_PREFIX}/", text)


def _proxy_request(method: str, url: str, body: bytes,
                   content_type: str, auth: str) -> Tuple[int, bytes, dict]:
    req_headers = {}
    if content_type:
        req_headers["Content-Type"] = content_type
    if auth:
        req_headers["Authorization"] = auth
    req = urllib.request.Request(
        url, data=body if body else None, headers=req_headers, method=method
    )
    try:
        with _OPENER.open(req, timeout=30) as resp:
            status, data = resp.status, resp.read()
            headers = {k: v for k, v in resp.headers.items()
                       if k.lower() not in _SKIP_HEADERS}
            return status, data, headers
    except urllib.error.HTTPError as e:
        headers = {k: v for k, v in e.headers.items()
                   if k.lower() not in _SKIP_HEADERS}
        return e.code, e.read(), headers
    except urllib.error.URLError as e:
        import json
        payload = json.dumps({"detail": f"xiaomusic 不可达: {e}"}).encode("utf-8")
        return 502, payload, {"Content-Type": "application/json; charset=utf-8"}


def _rewrite_headers(headers: dict) -> dict:
    """重定向 Location 同样要加 /xm 前缀，避免跳出代理落到主服务根路径。"""
    for key in ("Location", "location"):
        if key in headers:
            loc = headers[key]
            if loc.startswith("/") and not loc.startswith("//") and not loc.startswith(_PREFIX + "/"):
                headers[key] = _PREFIX + loc
    return headers


async def _handle(request: Request, path: str):
    url = f"{_UPSTREAM}/{path}" if path else _UPSTREAM + "/"
    if request.url.query:
        url += "?" + request.url.query
    body = await request.body()
    content_type = request.headers.get("content-type", "")
    auth = request.headers.get("authorization", "")

    status, data, headers = await asyncio.to_thread(
        _proxy_request, request.method, url, body, content_type, auth
    )
    headers = _rewrite_headers(headers)

    ctype = headers.get("Content-Type", headers.get("content-type", ""))
    if any(t in ctype for t in _TEXT_TYPES) and data:
        try:
            text = data.decode("utf-8", "replace")
            data = _rewrite(text).encode("utf-8")
            headers["Content-Type"] = ctype.split(";")[0] + "; charset=utf-8"
        except Exception:
            pass

    return Response(content=data, status_code=status, headers=headers)


router = APIRouter()
_METHODS = ["GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS"]


@router.api_route(_PREFIX, methods=_METHODS)
@router.api_route(_PREFIX + "/", methods=_METHODS)
async def xm_root(request: Request):
    return await _handle(request, "")


@router.api_route(_PREFIX + "/{path:path}", methods=_METHODS)
async def xm_proxy(request: Request, path: str):
    return await _handle(request, path)


@router.api_route("/music/{path:path}", methods=["GET", "HEAD"])
async def xm_music(request: Request, path: str):
    """xiaomusic 音频流透传：小爱按 hostname:8899/music/... 拉流。

    二进制音频不做文本重写，直接转发到容器内 58091 的 /music/。
    这样 58091 无需对局域网暴露，音频统一从 8899 出入。
    """
    url = f"{_UPSTREAM}/music/{path}"
    if request.url.query:
        url += "?" + request.url.query
    body = await request.body()
    status, data, headers = await asyncio.to_thread(
        _proxy_request, request.method, url, body,
        request.headers.get("content-type", ""),
        request.headers.get("authorization", ""),
    )
    return Response(content=data, status_code=status, headers=headers)
