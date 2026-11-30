# 腾讯云 SCF 云函数部署指南（微信 API 固定 IP 代理）

## 核心思路

SCF 云函数开启「固定公网出口 IP」后，函数访问公网走一个**随机分配的 EIP**。
把这个 EIP 加进公众号白名单，本地请求发给云函数，云函数用固定 IP 替你调微信 API。

## 部署步骤

### 1. 打 zip

`main.py` 单文件即是全部，直接压：

```bash
cd scf && zip wx-proxy.zip main.py
```

### 2. 控制台创建函数

- 登录 [SCF 控制台](https://console.cloud.tencent.com/scf)，新建函数 →「从头开始」
- 函数类型：**事件函数**（不需要 Web 函数）
- 运行环境：Python 3.9 及以上（纯标准库，哪个版本都行）
- 执行方法：`main.main_handler`（文件名.函数名）
- 提交方式：本地上传 zip
- 内存 128MB、超时 30s 足够

### 3. 配环境变量（函数配置 → 环境变量）

| Key | Value |
|---|---|
| `PROXY_KEY` | 一个足够长的随机串 |
| `WX_APPID` | 公众号 AppID |
| `WX_SECRET` | 公众号 AppSecret |

### 4. 开启固定公网出口 IP（关键一步）

函数配置 → 编辑 → 网络配置：

1. 开启「公网访问」
2. 开启「**固定公网出口 IP**」→ 保存
3. 稍等片刻，配置页会显示分配到的 EIP（如 `203.0.113.10`）

**把这个 EIP 加进公众号后台 IP 白名单（需管理员扫码）。**

### 5. 开触发方式（二选一）

**推荐：函数 URL**（最简单）

- 函数配置 → 函数 URL → 开启，鉴权选「免鉴权」（我们自己在代码里校验 X-Proxy-Key）
- 得到形如 `https://xxx-1234567890.ap-guangzhou.tencentscf.com/` 的地址

或者 API 网关：

- 触发器 → 创建 → API 网关触发，请求方法选 ANY，鉴权免鉴权
- 记下最终 URL

### 6. 验证

```bash
BASE=https://xxx-1234567890.ap-guangzhou.tencentscf.com

# 健康检查（回报云函数出口 IP，应等于白名单里的 EIP）
curl $BASE/health

# 错 key 被拒
curl -H "X-Proxy-Key: wrong" $BASE/wx/token
# → 401

# 正确姿势
curl -H "X-Proxy-Key: 你的key" $BASE/wx/token
curl -H "X-Proxy-Key: 你的key" $BASE/wx/mp/cgi-bin/tags/get
```

## ⚠️ 必读的坑（来自官方文档 + 社区实测）

1. **同地域同账号共享 EIP**：所有开了固定出口 IP 且**未挂 VPC** 的函数共用同一个
   EIP。对你的单公众号场景这是好事（一个 IP 一条白名单搞定）；但如果你以后有多个
   业务要不同白名单，就得走「VPC 子网 + NAT 网关 + 独立 EIP」的拆分方案。
2. **每个地域最多 5 个固定公网出口 IP**（默认池），够用但别浪。
3. **想换 IP**：必须把同地域同账号下所有函数的固定出口 IP 全部关掉再重开，才会随机
   分配新 EIP——不是按函数粒度换的。
4. **开启固定出口后带宽受限**：SCF 固定 EIP 走平台网关转发，大流量场景（如批量传
   视频）会慢。公众号 API 都是 JSON 小包，无感。
5. **AppSecret 放云端环境变量**：本地代码从此不再接触 AppSecret，反而比「Secret 硬
   编码在本地脚本里」更安全。

## 成本

按量付费：每月免费额度（100 万次调用 + 40 万 GB-s）对这个代理场景是降维打击——
个人自媒体发布频率，基本月成本 ≈ EIP 保持费（按量后付费闲置 EIP 约几毛/天）。
不用时把固定出口 IP 开关关掉即可停止计费（关了 EIP 会被回收，重开会随机换新 IP，
需重新加白，所以建议常开）。
