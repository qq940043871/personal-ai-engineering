# -*- coding: utf-8 -*-
"""本地模拟 SCF 事件调用 scf/main.py 的 main_handler，验证路由/鉴权/转发逻辑。"""
import json
import sys
import os

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "scf"))

os.environ["PROXY_KEY"] = "test-key-123"
os.environ["WX_APPID"] = "fakeappid"
os.environ["WX_SECRET"] = "fakesecret"

# import 时机在 setenv 之后，保证模块读到正确的 env
import main  # noqa: E402


def show(title, event):
    print(f"--- {title} ---")
    out = main.main_handler(event, None)
    print(json.dumps(out, ensure_ascii=False)[:300])
    print()


# 1. 函数 URL 格式：health（免鉴权）
show("1. health (函数URL格式)", {
    "requestContext": {"http": {"method": "GET"}},
    "rawPath": "/health",
    "rawQueryString": "",
    "headers": {},
    "body": None, "isBase64Encoded": False,
})

# 2. 错误 key 应 401
show("2. 错 key (应401)", {
    "requestContext": {"http": {"method": "GET"}},
    "rawPath": "/wx/token",
    "rawQueryString": "",
    "headers": {"x-proxy-key": "wrong"},
    "body": None, "isBase64Encoded": False,
})

# 3. 透传模式：假 appid 打真实微信接口，应返回 40013
show("3. 透传(应40013)", {
    "requestContext": {"http": {"method": "GET"}},
    "rawPath": "/wx/cgi-bin/token",
    "rawQueryString": "grant_type=client_credential&appid=fakeappid&secret=fakesecret",
    "headers": {"x-proxy-key": "test-key-123"},
    "body": None, "isBase64Encoded": False,
})

# 4. API 网关格式 + 自动注入模式（假 appid 取 token 失败，应 502）
show("4. API网关格式 注入模式(应502)", {
    "httpMethod": "GET",
    "path": "/wx/mp/cgi-bin/tags/get",
    "queryString": {},
    "headerParameters": {"x-proxy-key": "test-key-123"},
    "body": None, "isBase64Encoded": False,
})

# 5. API 网关带 release 前缀路径的兼容
show("5. API网关 /release 前缀兼容", {
    "httpMethod": "GET",
    "path": "/release/wx/cgi-bin/token",
    "queryString": {"grant_type": "client_credential",
                    "appid": "fakeappid", "secret": "fakesecret"},
    "headerParameters": {"x-proxy-key": "test-key-123"},
    "body": None, "isBase64Encoded": False,
})
