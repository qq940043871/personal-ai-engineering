# -*- coding: utf-8 -*-
"""
微信公众号 API 固定出口 IP 代理（腾讯云 SCF 云函数版）

原理与轻量服务器版相同，区别在于：
    - 运行在 SCF 云函数里，开启「固定公网出口 IP」后出口为固定 EIP
    - 纯标准库实现（urllib），无需 pip，zip 上传即用
    - 支持两种触发方式：函数 URL / API 网关（自动识别事件格式）

路由设计（与 lighthouse/server.py 保持一致的心智模型）：
    GET  /health          —— 健康检查 + 回报出口 IP
    GET  /wx/token        —— 代管 access_token（内存缓存）
    ANY  /wx/{path}        —— 透传到 api.weixin.qq.com/{path}
    ANY  /wx/mp/{path}     —— 自动注入 access_token 后转发

环境变量（在 SCF 控制台配置）：
    PROXY_KEY   客户端必须带的密钥（X-Proxy-Key 头）
    WX_APPID    公众号 AppID（代管 token 模式用）
    WX_SECRET   公众号 AppSecret

部署：见同目录 deploy.md
"""

import json
import os
import time
import urllib.request
import urllib.parse
import urllib.error

WX_API_BASE = "https://api.weixin.qq.com"
IP_ECHO = "https://ifconfig.me/ip"

PROXY_KEY = os.environ.get("PROXY_KEY", "change-me-please")
WX_APPID = os.environ.get("WX_APPID", "")
WX_SECRET = os.environ.get("WX_SECRET", "")

# --------------------------------------------------------------------------
# access_token 缓存：SCF 实例是常驻复用的（非预留实例也会温一段时间），
# 模块级变量在实例存活期内有效。实例冷启动后第一次会重新获取。
# --------------------------------------------------------------------------
_token_state = {"token": "", "expire_at": 0.0}


def _http_json(url, timeout=10):
    """GET 一个返回 JSON 的 URL（stdlib 版的 httpx.get().json()）。"""
    req = urllib.request.Request(url, headers={"User-Agent": "scf-wx-proxy"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _get_token():
    now = time.time()
    if _token_state["token"] and now < _token_state["expire_at"] - 300:
        return _token_state["token"]
    if not WX_APPID or not WX_SECRET:
        raise RuntimeError("WX_APPID / WX_SECRET not configured")
    params = urllib.parse.urlencode({
        "grant_type": "client_credential",
        "appid": WX_APPID,
        "secret": WX_SECRET,
    })
    data = _http_json(f"{WX_API_BASE}/cgi-bin/token?{params}")
    if "access_token" not in data:
        raise RuntimeError(f"weixin token api failed: {data}")
    _token_state["token"] = data["access_token"]
    _token_state["expire_at"] = now + int(data.get("expires_in", 7200))
    return _token_state["token"]


def _relay(method, path, query, body, inject_token):
    """把请求转发给微信 API，返回 (status, body_bytes, content_type)。
    返回值顺序与 _resp(status, body, content_type) 一一对应，可直接 _resp(*_relay(...))。"""
    query = dict(query)
    if inject_token:
        query["access_token"] = _get_token()
    url = f"{WX_API_BASE}/{path}"
    if query:
        url += "?" + urllib.parse.urlencode(query)
    req = urllib.request.Request(url, data=body if body else None, method=method)
    if body:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, resp.read(), resp.headers.get("Content-Type", "application/json")
    except urllib.error.HTTPError as e:
        return e.code, e.read(), e.headers.get("Content-Type", "application/json")


def _resp(status, body, content_type="application/json"):
    return {
        "statusCode": status,
        "headers": {"Content-Type": content_type},
        "body": body.decode("utf-8") if isinstance(body, bytes) else body,
        "isBase64Encoded": False,
    }


# --------------------------------------------------------------------------
# 事件入口：自动识别 API 网关 / 函数 URL 两种格式
# --------------------------------------------------------------------------

def main_handler(event, context):  # noqa: ANN001
    # --- 解析 method / path / query / headers / body ---
    # 三种事件格式分流（特征判断，不靠猜）：
    #   * 函数 URL：有 rawQueryString / requestContext.http
    #   * API 网关：有 httpMethod + queryString
    #   * CloudBase HTTP 访问服务：有 httpMethod + queryStringParameters + requestContext
    #     （实测：path 已不含访问路径前缀，query 在 queryStringParameters）
    if "rawQueryString" in event and "httpMethod" not in event:
        # 函数 URL（Function URL）事件格式
        path = event.get("rawPath") or event["path"]
        method = event.get("requestContext", {}).get("http", {}).get("method", "GET")
        query = urllib.parse.parse_qs(event.get("rawQueryString", ""),
                                      keep_blank_values=True)
        query = {k: v[0] for k, v in query.items()}
        headers = {k.lower(): v for k, v in (event.get("headers") or {}).items()}
        body = event.get("body") or b""
        if event.get("isBase64Encoded") and isinstance(body, str):
            import base64
            body = base64.b64decode(body)
    else:
        # API 网关 / CloudBase HTTP 访问服务事件格式
        method = event.get("httpMethod", "GET")
        path = event.get("path", "")
        qs_params = event.get("queryStringParameters")
        if qs_params is not None:
            query = dict(qs_params)
        else:
            query = {k: v if isinstance(v, str) else v[-1]
                     for k, v in (event.get("queryString") or {}).items()}
        raw_headers = event.get("headers") or event.get("headerParameters") or {}
        headers = {k.lower(): v for k, v in raw_headers.items()}
        body = event.get("body") or b""
        if event.get("isBase64Encoded") and isinstance(body, str):
            import base64
            body = base64.b64decode(body)

    path = path.lstrip("/")
    # 兼容带 /default/函数名 前缀的 API 网关 path
    if path.startswith("wx/") is False and "/wx/" in path:
        path = path[path.index("/wx/") + 1:]

    # --- 鉴权 ---
    if path != "health":
        if headers.get("x-proxy-key", "") != PROXY_KEY:
            return _resp(401, json.dumps({"detail": "invalid proxy key"}))

    # --- 路由 ---
    if path == "health":
        # ifconfig.me 返回纯文本，不走 _http_json
        try:
            with urllib.request.urlopen(IP_ECHO, timeout=10) as resp:
                egress_ip = resp.read().decode().strip()
        except Exception as e:  # noqa: BLE001
            egress_ip = f"lookup failed: {e}"
        return _resp(200, json.dumps({"status": "ok", "egress_ip": egress_ip}))

    if path == "wx/debug":
        # 调试端点：倾倒整个原始事件（长字段截断），排查各平台事件格式差异
        raw = {}
        for k, v in event.items():
            if k == "headers":
                raw[k] = {hk: hv[:60] for hk, hv in (v or {}).items()}
            elif isinstance(v, dict):
                raw[k] = {hk: (str(hv)[:100] if len(str(hv)) > 100 else hv)
                          for hk, hv in v.items()}
            else:
                raw[k] = str(v)[:150] if len(str(v)) > 150 else v
        return _resp(200, json.dumps(raw, ensure_ascii=False))

    if path == "wx/token":
        try:
            return _resp(200, json.dumps(
                {"access_token": _get_token(), "source": "scf-cache"}))
        except RuntimeError as e:
            return _resp(502, json.dumps({"detail": str(e)}))

    if path.startswith("wx/mp/"):
        try:
            return _resp(*_relay(method, path[len("wx/mp/"):], query, body,
                                 inject_token=True))
        except RuntimeError as e:
            return _resp(502, json.dumps({"detail": str(e)}))

    if path.startswith("wx/"):
        return _resp(*_relay(method, path[len("wx/"):], query, body,
                             inject_token=False))

    return _resp(404, json.dumps({"detail": "not found", "path": path}))
