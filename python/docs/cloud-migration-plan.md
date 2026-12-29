# 购物商城APP — 云端数据库迁移方案

> 当前版本：本地JSON存储（products.json / orders.json / users.json / categories.json）
> 目标版本：云端数据库存储 + RESTful API + 多端实时同步
> 适用平台：PC端（Windows）、Android移动端

---

## 一、现状分析

### 1.1 当前数据模型

| 数据实体 | 存储文件 | 核心字段 | 当前管理方式 |
|---------|---------|---------|------------|
| 商品(Product) | `products.json` | id, name, price(成本), suggest(零售), stock, category, images... | `Database` 类读写JSON |
| 订单(Order) | `orders.json` | order_id, user_phone, items[], subtotal, discount, total, status... | `OrderManager` 类读写JSON |
| 用户(User) | `users.json` | username, phone, password, email, usual_address[]... | `UserManager` 类读写JSON |
| 分类(Category) | `categories.json` | id, name, icon, description... | `InventoryManager` 读写JSON |
| 购物车(Cart) | 内存（运行时） | items{}, coupon | `ShoppingCart` 类，纯内存，无持久化 |

### 1.2 当前痛点

- **更新APP需手动导数据**：每次版本升级/APK重装，需导出4个JSON文件再导入
- **无多端同步**：同一账号在PC和手机上数据不互通
- **无数据备份**：手机丢失/损坏即数据丢失
- **无并发控制**：多用户同时修改商品库存可能产生竞态条件
- **图片本地存储**：商品图片存在本地，APK打包后无法动态更新
- **购物车不持久化**：退出APP购物车清空

---

## 二、总体架构设计

```
┌─────────────────────────────────────────────────────────────────────────┐
│                              客户端层 (Client)                           │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐                  │
│  │   PC端应用    │  │  Android APP │  │  未来: iOS   │                  │
│  │  (Kivy+Python)│  │(Kivy+Python) │  │   /Web/H5    │                  │
│  └──────┬───────┘  └──────┬───────┘  └──────┬───────┘                  │
│         │                  │                  │                          │
│         └──────────────────┴──────────────────┘                          │
│                            HTTPS / RESTful API                           │
└─────────────────────────────────────────────────────────────────────────┘
                                    │
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                              网关层 (Gateway)                            │
│  ┌─────────────────────────────────────────────────────────────────────┐│
│  │  Nginx / Traefik / AWS ALB                                          ││
│  │  • SSL终止  • 负载均衡  • 限流防刷  • 静态资源(CDN)                  ││
│  └─────────────────────────────────────────────────────────────────────┘│
└─────────────────────────────────────────────────────────────────────────┘
                                    │
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                              服务端层 (Backend)                          │
│  ┌─────────────────────────────────────────────────────────────────────┐│
│  │  Python + FastAPI / Flask / Django REST Framework                   ││
│  │  • 用户认证(JWT)  • 业务API  • 权限控制  • 数据校验                  ││
│  └─────────────────────────────────────────────────────────────────────┘│
└─────────────────────────────────────────────────────────────────────────┘
                                    │
                    ┌───────────────┼───────────────┐
                    ▼               ▼               ▼
┌───────────────────────┐ ┌─────────────────┐ ┌─────────────────────────┐
│   关系型数据库 (RDS)    │ │   对象存储 (OSS)  │ │      缓存层 (Redis)      │
│  PostgreSQL / MySQL   │ │  阿里云OSS/七牛云 │ │  • 会话Token             │
│  • 用户/商品/订单/分类  │ │  • 商品图片       │ │  • 热点商品缓存          │
│  • ACID事务保障        │ │  • 用户头像       │ │  • 库存预扣计数器        │
└───────────────────────┘ └─────────────────┘ └─────────────────────────┘
```

---

## 三、技术选型对比与推荐

### 3.1 后端框架

| 方案 | 优势 | 劣势 | 推荐度 |
|------|------|------|--------|
| **FastAPI** (推荐) | 异步高性能、自动API文档、类型校验、Python原生 | 生态较新，大公司用例相对少 | ⭐⭐⭐⭐⭐ |
| Django REST | 生态成熟、Admin后台开箱即用、ORM强大 | 较重、异步支持弱、性能一般 | ⭐⭐⭐⭐ |
| Flask + SQLAlchemy | 轻量灵活、社区庞大 | 需自己组装很多组件、无内置异步 | ⭐⭐⭐ |

**推荐：FastAPI + SQLAlchemy 2.0 (async)** — 与现有Python技术栈一致，学习成本低，性能优异。

### 3.2 数据库

| 方案 | 优势 | 劣势 | 推荐度 |
|------|------|------|--------|
| **PostgreSQL** (推荐) | 功能丰富、JSON支持好、并发强、开源免费 | 运维略复杂 | ⭐⭐⭐⭐⭐ |
| MySQL 8.0 | 国内生态好、运维人员多 | 复杂查询弱于PG | ⭐⭐⭐⭐ |
| SQLite(不推荐云端) | 轻量 | 不支持高并发、无网络访问 | ⭐ |
| MongoDB | 灵活Schema | 事务支持弱、内存占用高 | ⭐⭐⭐ |

**推荐：PostgreSQL 15+** — 当前数据关系清晰，适合关系型数据库；JSONB字段可灵活扩展商品规格等半结构化数据。

### 3.3 云服务提供商

| 方案 | 优势 | 月成本估算(起步) |
|------|------|-----------------|
| **阿里云** (推荐国内) | 国内访问快、备案方便、生态完整 | ¥150-300/月 |
| 腾讯云 | 价格竞争强、微信生态集成好 | ¥150-300/月 |
| AWS(亚马逊云) | 全球部署、技术领先 | $30-50/月 |
| 华为云 | 政企市场强、安全可靠 | ¥150-300/月 |

**推荐：阿里云** — 国内Android应用服务器首选，与备案、域名、OSS配合成熟。

---

## 四、数据库Schema设计

### 4.1 ER关系图

```
┌─────────────┐       ┌─────────────┐       ┌─────────────┐
│   users     │       │   orders    │       │ order_items │
├─────────────┤       ├─────────────┤       ├─────────────┤
│ id (PK)     │◄──────┤ user_id(FK) │       │ id (PK)     │
│ username    │       │ id (PK)     │◄──────┤ order_id(FK)│
│ phone (UK)  │       │ status      │       │ product_id  │
│ password_hash│      │ subtotal    │       │ product_name│
│ email       │       │ discount    │       │ price       │
│ avatar_url  │       │ total       │       │ suggest     │
│ created_at  │       │ address     │       │ discount_price│
└─────────────┘       │ payment_method      │ quantity    │
                      │ created_at  │       │ subtotal    │
                      └─────────────┘       └─────────────┘
                            │
                            │ 1:N
                            ▼
                    ┌───────────────┐
                    │ user_addresses│
                    ├───────────────┤
                    │ id (PK)       │
                    │ user_id (FK)  │
                    │ name          │
                    │ phone         │
                    │ detail        │
                    │ is_default    │
                    └───────────────┘

┌─────────────┐       ┌─────────────┐
│ categories  │       │  products   │
├─────────────┤       ├─────────────┤
│ id (PK)     │◄──────┤ category_id │
│ name (UK)   │       │ id (PK)     │
│ icon        │       │ name        │
│ description │       │ price       │
│ created_at  │       │ suggest     │
└─────────────┘       │ stock       │
                      │ unit        │
                      │ images[]    │
                      │ specs(JSON) │
                      │ sales_count │
                      │ is_featured │
                      │ created_at  │
                      └─────────────┘
```

### 4.2 详细表结构 (PostgreSQL DDL)

```sql
-- 用户表
CREATE TABLE users (
    id              SERIAL PRIMARY KEY,
    username        VARCHAR(50) NOT NULL,
    phone           VARCHAR(11) UNIQUE NOT NULL,
    password_hash   VARCHAR(255) NOT NULL,  -- bcrypt哈希，绝不存明文
    email           VARCHAR(100),
    avatar_url      VARCHAR(500),
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 用户收货地址
CREATE TABLE user_addresses (
    id          SERIAL PRIMARY KEY,
    user_id     INTEGER REFERENCES users(id) ON DELETE CASCADE,
    name        VARCHAR(50) NOT NULL,       -- 收件人姓名
    phone       VARCHAR(11) NOT NULL,       -- 收件人电话
    detail      VARCHAR(255) NOT NULL,      -- 详细地址
    is_default  BOOLEAN DEFAULT FALSE
);

-- 商品分类
CREATE TABLE categories (
    id          SERIAL PRIMARY KEY,
    name        VARCHAR(50) UNIQUE NOT NULL,
    icon        VARCHAR(50) DEFAULT '',
    description VARCHAR(255) DEFAULT '',
    created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 商品表
CREATE TABLE products (
    id              VARCHAR(20) PRIMARY KEY,  -- 如: p001, p002 或 UUID
    name            VARCHAR(100) NOT NULL,
    description     TEXT,
    price           DECIMAL(10,2) NOT NULL,   -- 成本价
    suggest         DECIMAL(10,2) NOT NULL,   -- 零售价
    category_id     INTEGER REFERENCES categories(id),
    stock           INTEGER DEFAULT 0,
    unit            VARCHAR(10) DEFAULT '件',
    images          JSONB DEFAULT '[]',       -- 图片URL数组
    specifications  JSONB DEFAULT '{}',       -- 规格: {"颜色": ["红","蓝"], "尺码": ["M","L"]}
    sales_count     INTEGER DEFAULT 0,
    is_featured     BOOLEAN DEFAULT FALSE,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 订单表
CREATE TABLE orders (
    id              VARCHAR(30) PRIMARY KEY,  -- 如: ORD20250421143052XXXX
    user_id         INTEGER REFERENCES users(id),
    user_name       VARCHAR(50) NOT NULL,
    user_phone      VARCHAR(11) NOT NULL,
    subtotal        DECIMAL(10,2) NOT NULL,   -- 零售价小计
    discount        DECIMAL(10,2) DEFAULT 0,  -- 优惠金额
    total           DECIMAL(10,2) NOT NULL,   -- 实付金额
    address         VARCHAR(255) NOT NULL,
    payment_method  VARCHAR(20) DEFAULT 'cash',
    status          VARCHAR(20) DEFAULT 'pending',  -- pending/paid/shipped/delivered/cancelled
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 订单商品明细
CREATE TABLE order_items (
    id              SERIAL PRIMARY KEY,
    order_id        VARCHAR(30) REFERENCES orders(id) ON DELETE CASCADE,
    product_id      VARCHAR(20) NOT NULL,
    product_name    VARCHAR(100) NOT NULL,
    price           DECIMAL(10,2) NOT NULL,       -- 成本价(用于利润统计)
    suggest         DECIMAL(10,2) NOT NULL,       -- 零售价
    discount_price  DECIMAL(10,2) NOT NULL,       -- 实际成交价
    quantity        INTEGER NOT NULL,
    subtotal        DECIMAL(10,2) NOT NULL        -- discount_price * quantity
);

-- 购物车持久化（解决当前购物车退出即丢失问题）
CREATE TABLE cart_items (
    id              SERIAL PRIMARY KEY,
    user_id         INTEGER REFERENCES users(id) ON DELETE CASCADE,
    product_id      VARCHAR(20) NOT NULL,
    quantity        INTEGER DEFAULT 1,
    discount_price  DECIMAL(10,2),                -- NULL表示按零售价
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(user_id, product_id)
);

-- 索引优化
CREATE INDEX idx_orders_user_id ON orders(user_id);
CREATE INDEX idx_orders_created_at ON orders(created_at);
CREATE INDEX idx_order_items_order_id ON order_items(order_id);
CREATE INDEX idx_products_category ON products(category_id);
CREATE INDEX idx_products_featured ON products(is_featured) WHERE is_featured = TRUE;
```

---

## 五、RESTful API 设计

### 5.1 接口清单

| 模块 | 方法 | 接口路径 | 说明 | 认证 |
|------|------|---------|------|------|
| **认证** | POST | `/api/v1/auth/register` | 用户注册 | 否 |
| | POST | `/api/v1/auth/login` | 用户登录（返回JWT） | 否 |
| | POST | `/api/v1/auth/refresh` | 刷新Token | 是 |
| **用户** | GET | `/api/v1/users/me` | 获取当前用户信息 | 是 |
| | PUT | `/api/v1/users/me` | 更新用户信息 | 是 |
| | PUT | `/api/v1/users/password` | 修改密码 | 是 |
| **地址** | GET | `/api/v1/addresses` | 获取收货地址列表 | 是 |
| | POST | `/api/v1/addresses` | 添加收货地址 | 是 |
| | PUT | `/api/v1/addresses/{id}` | 修改地址 | 是 |
| | DELETE | `/api/v1/addresses/{id}` | 删除地址 | 是 |
| **商品** | GET | `/api/v1/products` | 商品列表(支持分类筛选/搜索/分页) | 否 |
| | GET | `/api/v1/products/{id}` | 商品详情 | 否 |
| | POST | `/api/v1/products` | 新增商品(管理员) | 是 |
| | PUT | `/api/v1/products/{id}` | 修改商品(管理员) | 是 |
| | DELETE | `/api/v1/products/{id}` | 删除商品(管理员) | 是 |
| **分类** | GET | `/api/v1/categories` | 分类列表 | 否 |
| | POST | `/api/v1/categories` | 新增分类(管理员) | 是 |
| **购物车** | GET | `/api/v1/cart` | 获取购物车 | 是 |
| | POST | `/api/v1/cart` | 添加商品到购物车 | 是 |
| | PUT | `/api/v1/cart/{product_id}` | 更新数量/折扣价 | 是 |
| | DELETE | `/api/v1/cart/{product_id}` | 删除购物车商品 | 是 |
| | DELETE | `/api/v1/cart` | 清空购物车 | 是 |
| **订单** | POST | `/api/v1/orders` | 提交订单 | 是 |
| | GET | `/api/v1/orders` | 我的订单列表 | 是 |
| | GET | `/api/v1/orders/{id}` | 订单详情 | 是 |
| | DELETE | `/api/v1/orders/{id}` | 删除订单 | 是 |
| | GET | `/api/v1/orders/stats` | 利润统计(按年/月聚合) | 是 |
| **图片** | POST | `/api/v1/upload` | 上传图片(返回URL) | 是 |

### 5.2 关键接口示例

**登录请求**
```http
POST /api/v1/auth/login
Content-Type: application/json

{
    "phone": "13800138000",
    "password": "123456"
}
```

**登录响应**
```json
{
    "code": 200,
    "data": {
        "access_token": "eyJhbGciOiJIUzI1NiIs...",
        "token_type": "bearer",
        "expires_in": 604800,
        "user": {
            "id": 1,
            "username": "demo",
            "phone": "13800138000",
            "avatar_url": "https://oss.example.com/avatars/default.png"
        }
    }
}
```

**提交订单请求**
```http
POST /api/v1/orders
Authorization: Bearer eyJhbGciOiJIUzI1NiIs...
Content-Type: application/json

{
    "items": [
        {
            "product_id": "p001",
            "quantity": 2,
            "discount_price": 8599.00
        }
    ],
    "address": "北京市朝阳区xxx街道",
    "payment_method": "cash"
}
```

**提交订单响应**
```json
{
    "code": 200,
    "data": {
        "order_id": "ORD20250421143052A3B7",
        "subtotal": 17998.00,
        "discount": 800.00,
        "total": 17198.00,
        "status": "delivered",
        "created_at": "2025-04-21T14:30:52+08:00"
    }
}
```

---

## 六、客户端改造方案

### 6.1 网络层封装（新增）

```python
# screens/components/api_client.py
import json
import asyncio
from typing import Optional, Dict, Any
from kivy.logger import Logger

class APIClient:
    """云端API客户端"""
    
    BASE_URL = "https://your-domain.com/api/v1"  # 生产环境
    # BASE_URL = "http://192.168.1.100:8000/api/v1"  # 局域网调试
    
    def __init__(self):
        self.access_token: Optional[str] = None
        self.refresh_token: Optional[str] = None
    
    async def request(self, method: str, endpoint: str, **kwargs) -> Dict:
        """异步HTTP请求封装"""
        import aiohttp
        
        url = f"{self.BASE_URL}{endpoint}"
        headers = kwargs.pop('headers', {})
        
        if self.access_token:
            headers['Authorization'] = f'Bearer {self.access_token}'
        
        async with aiohttp.ClientSession() as session:
            async with session.request(method, url, headers=headers, **kwargs) as resp:
                data = await resp.json()
                if resp.status >= 400:
                    raise APIError(data.get('message', '请求失败'))
                return data
    
    async def login(self, phone: str, password: str) -> Dict:
        """登录并保存Token"""
        resp = await self.request('POST', '/auth/login', json={
            'phone': phone,
            'password': password
        })
        self.access_token = resp['data']['access_token']
        return resp['data']['user']
```

### 6.2 数据层替换策略（渐进式）

| 现有类 | 改造方式 | 说明 |
|--------|---------|------|
| `UserManager` | 重写为API调用 | 注册/登录/修改密码全部走服务端 |
| `Database` | 重写为API调用 | 商品列表/详情走服务端，本地保留图片缓存 |
| `OrderManager` | 重写为API调用 | 订单增删改查全部走服务端 |
| `InventoryManager` | 重写为API调用 | 分类CRUD走服务端 |
| `ShoppingCart` | 新增持久化 | 每次变更同步到服务端`/api/v1/cart` |

### 6.3 离线兼容策略（可选增强）

考虑到商场/仓库等场景可能网络不稳定，建议增加：

```
本地SQLite缓存层
├── 在线时：读写服务端，同步更新本地缓存
├── 离线时：读本地缓存，写操作入队列
└── 恢复网络：按序执行待同步队列
```

---

## 七、安全方案

### 7.1 认证与授权

- **JWT Token**：登录成功后下发 `access_token`（有效期7天）+ `refresh_token`（有效期30天）
- **Token刷新**：`access_token` 过期后用 `refresh_token` 换取新的，用户无感知
- **密码安全**：服务端使用 `bcrypt` 哈希存储，成本因子12
- **传输安全**：全站强制 HTTPS，HSTS头部

### 7.2 数据安全

- **SQL注入防护**：使用ORM参数化查询，禁止字符串拼接SQL
- **XSS防护**：API返回JSON，不渲染用户输入的HTML
- **敏感字段加密**：手机号、地址等可选AES加密存储
- **操作日志**：关键操作（删订单、改价格）记录操作人+IP+时间

### 7.3 接口安全

- **限流**：单IP 100次/分钟，登录接口 5次/分钟（防暴力破解）
- **防重放**：敏感接口（支付/下单）加入时间戳+随机数校验
- **CORS**：仅允许APP域名访问API

---

## 八、云服务器硬件配置

### 8.1 起步配置（日均100单以下，1-5人使用）

| 组件 | 配置 | 月费用 |
|------|------|--------|
| **云服务器ECS** | 2核4GB，5M带宽，CentOS 8/Ubuntu 22.04 | ¥150-200/月 |
| **PostgreSQL** | 阿里云RDS基础版，2核4GB，100GB SSD | ¥200-300/月 |
| **对象存储OSS** | 标准存储50GB，下行流量100GB/月 | ¥30-50/月 |
| **CDN** | 图片加速，100GB流量 | ¥20-30/月 |
| **域名+SSL** | .com域名 + 免费Let's Encrypt证书 | ¥60/年 |
| **合计** | | **约 ¥400-580/月** |

### 8.2 成长配置（日均1000单，10-50人使用）

| 组件 | 配置 | 月费用 |
|------|------|--------|
| **云服务器ECS** | 4核8GB × 2台（负载均衡），10M带宽 | ¥600-800/月 |
| **PostgreSQL** | 阿里云RDS高可用版，4核8GB，500GB SSD | ¥800-1200/月 |
| **Redis** | 阿里云Redis，2GB主从 | ¥200-300/月 |
| **对象存储OSS** | 标准存储500GB，下行流量1TB | ¥200-300/月 |
| **CDN** | 图片加速，1TB流量 | ¥150-200/月 |
| **域名+SSL** | .com域名 + 通配符SSL证书 | ¥300/年 |
| **合计** | | **约 ¥2000-3000/月** |

### 8.3 最低成本方案（自建服务器 / 内网使用）

如果仅在内网使用（如仓库局域网、办公室内部）：

| 方案 | 配置 | 费用 |
|------|------|------|
| **旧PC改造** | i5+8GB+SSD，安装Ubuntu Server | ¥0（利用旧设备） |
| **数据库** | 同一台机器运行PostgreSQL | ¥0 |
| **内网穿透**（可选） | 花生壳/ngrok，外网访问 | ¥0-30/月 |
| **UPS电源** | 防断电数据损坏 | ¥300-500（一次性） |

---

## 九、图片资源处理

当前图片方案问题：商品图片存储在本地 `./assets/image/`，APK打包后不可修改。

### 云端图片方案

```
1. 服务端部署后，开通阿里云OSS（对象存储）
2. 在管理后台（可新增一个简单的Web管理页）上传商品图片
3. 图片URL存入数据库 products.images 字段
4. 客户端用 AsyncImage 直接加载网络URL
5. Kivy自动缓存网络图片到本地
```

**OSS域名示例**：
```
https://shopping-cart.oss-cn-beijing.aliyuncs.com/products/p001_iphone15pro.jpg
```

### 客户端适配

```python
# product_card.py 中图片加载无需改动
# Kivy 的 AsyncImage 天然支持网络URL
from kivy.uix.image import AsyncImage

img = AsyncImage(source=product.images[0])  # 本地路径或网络URL均可
```

---

## 十、实施路线图

### Phase 1：服务端搭建（2-3周）

- [ ] 购买云服务器、域名备案
- [ ] 部署PostgreSQL数据库
- [ ] 开发FastAPI后端框架
- [ ] 实现用户认证模块（注册/登录/JWT）
- [ ] 实现商品/分类CRUD接口
- [ ] 配置OSS图片上传
- [ ] 部署Nginx + SSL证书

### Phase 2：客户端改造（2-3周）

- [ ] 封装 `APIClient` 网络层
- [ ] 改造 `UserManager` → 调用API
- [ ] 改造 `Database` → 调用API获取商品
- [ ] 改造 `ShoppingCart` → 服务端持久化
- [ ] 改造 `OrderManager` → 调用API
- [ ] 改造 `InventoryManager` → 调用API
- [ ] 图片加载适配网络URL

### Phase 3：数据迁移与测试（1周）

- [ ] 编写数据迁移脚本（JSON → PostgreSQL）
- [ ] 本地4个JSON文件数据导入云端
- [ ] 端到端功能测试
- [ ] 离线场景异常测试
- [ ] 性能压测（并发下单）

### Phase 4：上线与运维（持续）

- [ ] 部署生产环境
- [ ] 配置日志监控（阿里云SLS / 自建ELK）
- [ ] 配置告警（CPU>80%、磁盘>85%、接口5xx）
- [ ] 定期数据库备份（每日自动备份+保留7天）

---

## 十一、额外建议

### 11.1 管理后台

建议增加一个Web管理后台（可用FastAPI + Jinja2模板快速搭建，或独立React/Vue项目）：
- 商品上架/编辑/删除（带图片上传）
- 订单查询与状态修改
- 库存预警（库存<10自动标红）
- 利润报表导出（Excel/PDF）

### 11.2 蓝牙打印适配

当前蓝牙打印在客户端本地完成，云端化后无需改动：
- 订单提交到云端后，返回完整订单数据
- 客户端本地调用蓝牙打印机驱动打印小票
- 打印逻辑完全保留在APP端

### 11.3 多租户考虑

如果未来需要支持多个独立店铺：
- 在 `users` 表增加 `shop_id` 字段
- 在 `products` / `orders` 表增加 `shop_id` 字段
- 所有API自动按当前用户 `shop_id` 过滤数据

---

## 十二、成本总结

| 阶段 | 时间 | 人力 | 云费用/月 |
|------|------|------|----------|
| 开发期 | 5-7周 | 1名Python后端 + 1名客户端 | ¥400-600 |
| 运营期 | 持续 | 兼职运维 | ¥400-600（起步） |
| 扩展期 | 按需 | 按需增加 | ¥2000-3000（成长） |

---

*文档生成时间：2025-04-21*
*基于当前代码版本：本地JSON存储体系（price=成本价, suggest=零售价）*
