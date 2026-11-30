# wechat-proxy：微信公众号 API 固定出口 IP 代理

解决家用宽带动态 IP 导致的 `errcode 40164 invalid ip` 白名单问题。

## ✅ 当前线上状态（2026-11-25）

| 通道 | 地址 | 状态 |
|---|---|---|
| **主：轻量服务器** | `http://1.15.152.134:8321`（ap-shanghai, lhins-j0ap00ck） | **已上线，端到端验证通过**（真实 token / 真实草稿数据） |

本地用法（`client_example.py` 改三行）：

```python
PROXY_BASE = "http://1.15.152.134:8321"
PROXY_KEY  = "e66897716b82e6b70da637b1bd5e69ef"
MODE = "inject"   # 代理自动带 token，本地代码不碰 secret
```

个人订阅号注意：`tags/get` 等接口返回 48001 是账号权限限制（认证号专属），
与代理无关；草稿箱（draft/*）、素材（material/*）接口均可用。

## 其他实现

| 目录 | 方案 | 适用 |
|---|---|---|
| `lighthouse/` | 轻量云服务器自建代理（FastAPI + httpx）| 当前主通道，见 deploy.md |
| `scf/` | SCF 云函数（纯标准库） | 备用参考实现，见 deploy.md |

（CloudBase 备用通道已拆除：个人版环境不支持固定公网出口 IP，出口漂移导致
白名单无法生效，函数与 HTTP 访问路径已删除。）

路由设计两套实现一致：

```
GET  /health          健康检查 + 实时回报出口公网 IP（对照白名单用）
GET  /wx/token        代管 access_token（缓存 + 提前 5 分钟刷新）
ANY  /wx/{path}       透传：原样转发到 api.weixin.qq.com/{path}
ANY  /wx/mp/{path}    自动注入：把缓存的 access_token 塞进 query 后转发
```

所有请求（/health 除外）需带 `X-Proxy-Key` 头做鉴权。

## 本地验证

```bash
# 云函数 handler：无需部署，本地模拟三种事件格式调用
"C:/Users/qq940/anaconda3/python.exe" test_scf_local.py
```
