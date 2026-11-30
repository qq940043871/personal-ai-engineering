# -*- coding: utf-8 -*-
"""
微信公众号 API 固定出口 IP 代理（轻量云服务器版）

原理：
    本地脚本 / WorkBuddy / 定时任务
        │  (走公网，带 X-Proxy-Key 头)
        ▼
    轻量云服务器上的本服务（固定公网 IP，已在公众号后台加白）
        │  (httpx 直接转发)
        ▼
    api.weixin.qq.com

三种用法：
    1. 透传模式（推荐，兼容所有现有 SDK）：
       把你现有代码里的 https://api.weixin.qq.com 换成
       http://SERVER_IP:8000/wx  其余路径、参数、方法原样保留。
    2. 代管 token 模式：
       GET /wx/token  —— 代理层负责获取并缓存 access_token，
       提前 5 分钟刷新，避免并发/频繁刷新把别的端踢下线。
    3. 自动注入 token 模式（偷懒模式）：
       GET /wx/mp/cgi-bin/tags/get   —— 代理自动把缓存的 token
       塞进 query string，本地代码完全不用管 token。

部署：
    pip install fastapi uvicorn httpx
    PROXY_KEY=你自己设的密钥 WX_APPID=xxx WX_SECRET=xxx uvicorn server:app --host 0.0.0.0 --port 8000
    （生产建议挂 systemd，见同目录 deploy.md）
"""

import os
import time
import threading
import logging

import httpx
import uvicorn
from fastapi import FastAPI, Request, Response, HTTPException
from fastapi.responses import JSONResponse

# ----------------------------------------------------------------------------
# 配置（环境变量优先，也可直接改这里）
# ----------------------------------------------------------------------------
WX_API_BASE = "https://api.weixin.qq.com"
PROXY_KEY = os.environ.get("PROXY_KEY", "change-me-please")     # 客户端必须带的密钥
WX_APPID = os.environ.get("WX_APPID", "")                        # 代管 token 模式用
WX_SECRET = os.environ.get("WX_SECRET", "")                      # 代管 token 模式用
LISTEN_PORT = int(os.environ.get("PORT", "8000"))

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s [wx-proxy] %(message)s",
)
log = logging.getLogger("wx-proxy")

app = FastAPI(title="WeChat MP Fixed-IP Proxy", docs_url=None, redoc_url=None)

# ----------------------------------------------------------------------------
# 鉴权：放行 /health，其余一律要 X-Proxy-Key
# ----------------------------------------------------------------------------

@app.middleware("http")
async def auth_middleware(request: Request, call_next):
    if request.url.path not in ("/health", "/"):
        key = request.headers.get("x-proxy-key", "")
        if key != PROXY_KEY:
            return JSONResponse({"detail": "invalid proxy key"}, status_code=401)
    return await call_next(request)


@app.get("/health")
async def health():
    """健康检查，顺便实时回报出口公网 IP（应与公众号白名单一致）。"""
    async with httpx.AsyncClient(timeout=10) as c:
        try:
            r = await c.get("https://ifconfig.me/ip")
            egress_ip = r.text.strip()
        except Exception as e:  # noqa: BLE001
            egress_ip = f"lookup failed: {e}"
    return {"status": "ok", "egress_ip": egress_ip}


# ----------------------------------------------------------------------------
# access_token 缓存（代管 / 自动注入模式共用）
# ----------------------------------------------------------------------------

class TokenCache:
    def __init__(self) -> None:
        self._token = ""
        self._expire_at = 0.0
        self._lock = threading.Lock()

    def get(self) -> str:
        """拿缓存的 token；提前 300 秒刷新，防止踩着过期线。"""
        with self._lock:
            if self._token and time.time() < self._expire_at - 300:
                return self._token
            self._refresh_locked()
            return self._token

    def _refresh_locked(self) -> None:
        if not WX_APPID or not WX_SECRET:
            raise HTTPException(
                status_code=500,
                detail="WX_APPID / WX_SECRET not configured on proxy server",
            )
        url = f"{WX_API_BASE}/cgi-bin/token"
        params = {
            "grant_type": "client_credential",
            "appid": WX_APPID,
            "secret": WX_SECRET,
        }
        with httpx.Client(timeout=10) as c:  # 同步调用，在锁内执行
            r = c.get(url, params=params)
        data = r.json()
        if "access_token" not in data:
            log.warning("token refresh failed: %s", data)
            raise HTTPException(
                status_code=502,
                detail={"error": "weixin token api failed", "upstream": data},
            )
        self._token = data["access_token"]
        self._expire_at = time.time() + int(data.get("expires_in", 7200))
        log.info("access_token refreshed, expires_in=%s", data.get("expires_in"))


token_cache = TokenCache()


@app.get("/wx/token")
async def proxy_token():
    """代管模式：直接拿一个已缓存的 access_token。"""
    return {"access_token": token_cache.get(), "source": "proxy-cache"}


# ----------------------------------------------------------------------------
# 自动注入 token 模式：/wx/mp/{path} → .../{path}?access_token=...
# 注意：这条必须注册在「透传模式」之前，否则 /wx/{path:path} 会先把它吞掉
# ----------------------------------------------------------------------------

@app.api_route("/wx/mp/{path:path}", methods=["GET", "POST", "PUT", "DELETE"])
async def proxy_inject_token(path: str, request: Request):
    token = token_cache.get()
    params = dict(request.query_params)
    params["access_token"] = token
    target = f"{WX_API_BASE}/{path}"
    headers = {k: v for k, v in request.headers.items() if k.lower() not in HOP_HEADERS}
    body = await request.body()

    async with httpx.AsyncClient(timeout=30) as c:
        upstream = await c.request(
            request.method, target,
            headers=headers, params=params, content=body,
        )
    return Response(
        content=upstream.content,
        status_code=upstream.status_code,
        media_type=upstream.headers.get("content-type"),
    )


# ----------------------------------------------------------------------------
# 透传模式：/wx/{path} → api.weixin.qq.com/{path}
# ----------------------------------------------------------------------------

HOP_HEADERS = {
    "content-length", "host", "x-proxy-key",
    "connection", "keep-alive", "transfer-encoding",
    "content-encoding", "accept-encoding",
}


@app.api_route("/wx/{path:path}", methods=["GET", "POST", "PUT", "DELETE"])
async def proxy_passthrough(path: str, request: Request):
    target = f"{WX_API_BASE}/{path}"
    headers = {k: v for k, v in request.headers.items() if k.lower() not in HOP_HEADERS}
    body = await request.body()

    async with httpx.AsyncClient(timeout=30) as c:
        upstream = await c.request(
            request.method,
            target,
            headers=headers,
            params=dict(request.query_params),
            content=body,
        )

    # 透传模式下如果拿 token 报 40164，说明云服务器 IP 没加白 —— 直接提示，
    # 省得你在本地日志里翻半天。
    payload = upstream.json() if upstream.headers.get("content-type", "").startswith(
        "application/json") else {}
    if payload.get("errcode") == 40164:
        log.warning("upstream 40164: server IP not whitelisted, /health 可查出口 IP")

    resp_headers = {
        k: v for k, v in upstream.headers.items()
        if k.lower() not in HOP_HEADERS
    }
    return Response(
        content=upstream.content,
        status_code=upstream.status_code,
        headers=resp_headers,
        media_type=upstream.headers.get("content-type"),
    )


if __name__ == "__main__":
    uvicorn.run(app, host="0.0.0.0", port=LISTEN_PORT)
