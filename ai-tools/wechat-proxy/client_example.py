# -*- coding: utf-8 -*-
"""
本地客户端示例：你的公众号脚本从此只跟固定 IP 的代理说话。

把 PROXY_BASE / PROXY_KEY 换成你自己的，然后：

    # 透传模式 —— 已有代码只需把 api.weixin.qq.com 换成 PROXY_BASE + "/wx"
    # 自动注入模式 —— 连 token 都不用管，直接调业务接口
"""

import json
import urllib.request

# ===== 改这三行 =====
PROXY_BASE = "http://服务器IP:8000"      # 或 SCF 函数 URL，如 https://xxx.tencentscf.com
PROXY_KEY = "你的key"
MODE = "inject"                           # "passthrough" | "token" | "inject"


def call(path, params=None, data=None, method="GET"):
    """通过代理调微信 API。path 形如 cgi-bin/tags/get（不带域名）。"""
    if MODE == "inject":
        # 自动注入模式：代理自动带 token，最省心
        url = f"{PROXY_BASE}/wx/mp/{path}"
        if params:
            import urllib.parse
            url += "?" + urllib.parse.urlencode(params)
    elif MODE == "token":
        # 代管模式：先从代理拿 token，自己拼 URL
        token = json.loads(
            urllib.request.urlopen(
                urllib.request.Request(
                    f"{PROXY_BASE}/wx/token",
                    headers={"X-Proxy-Key": PROXY_KEY},
                )
            ).read()
        )["access_token"]
        url = f"{PROXY_BASE}/wx/{path}?access_token={token}"
    else:
        # 透传模式：完全按微信官方文档拼参数（appid/secret 或 token 自己带）
        url = f"{PROXY_BASE}/wx/{path}"
        if params:
            import urllib.parse
            url += "?" + urllib.parse.urlencode(params)

    req = urllib.request.Request(url, headers={"X-Proxy-Key": PROXY_KEY},
                                 method=method,
                                 data=json.dumps(data).encode() if data else None)
    if data:
        req.add_header("Content-Type", "application/json")
    return json.loads(urllib.request.urlopen(req, timeout=30).read())


if __name__ == "__main__":
    # 例：查公众号已有的标签（真实 appid 配好后应返回 tag 列表）
    print(call("cgi-bin/tags/get"))
