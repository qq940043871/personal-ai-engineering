# 轻量云服务器部署指南（微信 API 固定 IP 代理）

## ✅ 实际部署记录（2026-11-25，已上线）

- 实例：`lhins-j0ap00ck`（ap-shanghai，Ubuntu，公网 IP **1.15.152.134**）
- 服务：systemd `wx-proxy.service`，代码在 `/opt/wx-proxy/server.py`，端口 **8321**
- PROXY_KEY：`e66897716b82e6b70da637b1bd5e69ef`
- 防火墙：已放行 TCP 8321（限 125.42.0.0/16 家宽段）
- 验证：health/401/透传（微信返回 40013 invalid appid）全通
- **最终状态（2026-11-25）**：WX_APPID/WX_SECRET 已配置真值，主通道端到端验证通过——
  `/wx/token` 拿到真实 access_token，`/wx/mp/cgi-bin/draft/count` 返回真实草稿数据。
  公众号白名单已含本机 IP（1.15.152.134）。

## 前置条件

- 一台轻量应用服务器（你已经有了），任意 Linux 发行版均可
- 服务器防火墙/安全组放行一个端口（下文用 8000，建议只对你的常用 IP 段开放）
- 拿到服务器**固定公网 IP**，先去公众号后台加白：
  公众平台 → 设置与开发 → 基本配置 → IP 白名单 → 添加服务器 IP → 管理员扫码

## 部署步骤（以 Ubuntu 为例）

```bash
# 1. 装 python3-pip（一般自带 python3）
sudo apt update && sudo apt install -y python3-pip

# 2. 传代码上去（本地执行）
scp server.py root@你的服务器IP:/opt/wx-proxy/

# 3. 装依赖
pip3 install fastapi uvicorn httpx

# 4. 试跑（前台，确认能起来）
PROXY_KEY=一个足够长的随机串 WX_APPID=你的appid WX_SECRET=你的secret \
  python3 -m uvicorn server:app --host 0.0.0.0 --port 8000
```

## systemd 常驻

`/etc/systemd/system/wx-proxy.service`：

```ini
[Unit]
Description=WeChat MP Fixed-IP Proxy
After=network.target

[Service]
WorkingDirectory=/opt/wx-proxy
Environment=PROXY_KEY=一个足够长的随机串
Environment=WX_APPID=你的appid
Environment=WX_SECRET=你的secret
ExecStart=/usr/bin/python3 -m uvicorn server:app --host 0.0.0.0 --port 8000
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now wx-proxy
sudo systemctl status wx-proxy      # 看状态
journalctl -u wx-proxy -f           # 看日志
```

## 验证

```bash
# 在服务器上或本地：
curl http://服务器IP:8000/health
# → {"status":"ok","egress_ip":"x.x.x.x"}   ← 确认这个 IP 就是白名单里那个

# 错误的 key 应该被拒：
curl -H "X-Proxy-Key: wrong" http://服务器IP:8000/wx/cgi-bin/token
# → 401
```

## 本地怎么用（三选一）

```bash
# ① 透传模式：把代码里的 https://api.weixin.qq.com 换成下面这个，其他不动
http://服务器IP:8000/wx
# 例：
curl -H "X-Proxy-Key: 你的key" \
  "http://服务器IP:8000/wx/cgi-bin/token?grant_type=client_credential&appid=xxx&secret=yyy"

# ② 代管 token：
curl -H "X-Proxy-Key: 你的key" http://服务器IP:8000/wx/token

# ③ 自动注入（最省心，本地代码完全不用管 token）：
curl -H "X-Proxy-Key: 你的key" http://服务器IP:8000/wx/mp/cgi-bin/tags/get
```

## 安全提醒

- `X-Proxy-Key` 就是唯一的门锁，务必用长随机串（`openssl rand -hex 16`）
- 轻量服务器控制台防火墙只放行需要的端口；8000 别对全网裸奔
- 更稳妥的做法是上 HTTPS（Caddy/Nginx 反代 + Let's Encrypt），密钥不裸奔在公网
