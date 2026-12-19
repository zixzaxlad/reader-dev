# reader

阅读 3 服务器版，无需手机，支持多端浏览器直接阅读。

> 基于 [hectorqin/reader](https://github.com/hectorqin/reader) 持续维护，已合并社区 PR（#648 #653 #667 #668 #701）并新增本地书籍源文件更新、可视化书籍信息编辑、书签智能保持、书架搜索与多书缓存优化等特性。

## 核心功能

- **书源与阅读**：书源管理、多源并发搜索、书海探索、换源、多种翻页/滚动模式、手势支持、自定义主题与字体、文字替换过滤、听书、漫画（CBZ）、音频、RSS 订阅、Kindle 适配。
- **本地书籍管理**：支持导入本地书籍（TXT / EPUB / UMD / CBZ）、本地书仓、WebDAV 同步、书籍分组与定时更新书架。
- **本地书籍源文件直接更新**：
  - 支持对已添加的本地书籍直接上传新文件覆盖更新（`POST /reader3/updateLocalBook`），保留原书名、作者、分组、自定义封面与简介，更新前自动备份、失败自动回滚；
  - 支持从**书籍信息弹窗**、**阅读页目录弹窗**、**书籍管理列表**三个入口直接更新源文件，或通过「刷新」重新解析本地书仓/WebDAV 原路径文件。
- **书签与阅读进度智能保持**：
  - 更新书源或刷新目录后，即使章节前后有增删、重新编号、合并拆分或正文局部增删改，后端会按正文内容锚点与章节副标题自动重定位全部书签及当前阅读进度；
  - 前端阅读页支持三阶段容错段落定位，并支持在书签管理弹窗中一键添加当前页面书签。
- **可视化书籍信息编辑与目录同步**：
  - 在书架管理、书籍信息与书架编辑模式提供可视化表单编辑（替代纯文本 JSON，仍保留高级 JSON 入口），支持修改书名、作者、封面、分组、简介及本地 TXT/EPUB 分章规则（含实时目录预览）；
  - 修改书名或作者时后端（`POST /reader3/updateBookInfo`）自动重命名书籍数据文件夹，并同步迁移路径、章节缓存、书签与 WebDAV 进度；修改分章规则时自动重定位阅读进度与书签。
- **体验优化**：书架编辑模式与书籍管理均支持书名/作者搜索过滤；多书章节缓存与暖启动优化。

## 自行构建（Docker）

```bash
# 标准版（推荐，基于 Amazon Corretto 8 Alpine）
docker build -f Dockerfile.source -t reader:latest .

# Slim 版
docker build -f Dockerfile.slim -t reader:slim-latest .

# OpenJ9 版（启动快、低内存）
docker build -f Dockerfile.openj9 -t reader:openj9-latest .
```

## Docker 运行示例

```bash
docker run -d \
  --name reader \
  -p 4396:8080 \
  -v /home/reader/logs:/logs \
  -v /home/reader/storage:/storage \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e READER_APP_SECURE=true \
  -e READER_APP_SECUREKEY=adminpwd \
  -e READER_APP_INVITECODE=registercode \
  reader:latest
```

也可直接参考仓库中的 `docker-compose.yaml` 按需修改镜像名与目录映射后启动：

```bash
docker-compose up -d
```

## 致谢

- [hectorqin/reader](https://github.com/hectorqin/reader)
- [阅读 3.0 (Legado)](https://github.com/gedoor/legado)
