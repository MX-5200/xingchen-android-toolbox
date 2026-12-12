package app.xingchen.toolbox.tools

/** Real Android workflows from the original office / image / device plan. */
object NativeToolCatalog {
    private fun page(id: String, title: String, subtitle: String, category: ToolCategory) =
        ToolSpec(id, title, subtitle, category, emptyList(), listOf(ToolAction("open", "打开")), nativePage = true)

    val tools = listOf(
        page("video_parse", "视频解析", "分享文字解析、短视频、yt-dlp、画质选择与后台下载", ToolCategory.MEDIA),
        page("online_novel", "小说阅读", "在线搜索、章节目录、本机书架与 TXT 阅读进度", ToolCategory.READING),
        page("video_search", "影视大全", "影视源切换、搜索、选集与内置播放器", ToolCategory.MEDIA),
        page("online_music", "音乐播放", "在线搜索、本地导入、收藏与后台音乐播放", ToolCategory.MEDIA),
        page("temp_mail", "临时邮箱", "Temp Mail 与 YM 双来源，生成地址、收件和批量监控", ToolCategory.NETWORK),
        page("qr_code", "二维码", "生成文本和 Wi-Fi 二维码，从图片识别二维码与条码", ToolCategory.IMAGE),
        page("file_hash", "文件校验", "流式计算 SHA-256、MD5，比较参考值并校验下载文件", ToolCategory.OFFICE),
        page("archive_zip", "ZIP 压缩解压", "浏览 ZIP、选择性解压、压缩多文件与中文文件名", ToolCategory.OFFICE),
        page("focus_timer", "专注与倒数日", "番茄钟、倒计时、本机倒数日和完成提醒", ToolCategory.OFFICE),
        page("local_media", "本地影音处理", "视频裁剪压缩、转 GIF 与音频裁剪转换", ToolCategory.MEDIA),
        page("audio_extract", "视频提取音频", "从本机视频无损提取 AAC 音轨，保存或分享 M4A", ToolCategory.MEDIA),
        page("batch_image", "批量图片压缩", "多图转换、目标体积尝试、逐项结果与 ZIP", ToolCategory.IMAGE),
        page("pdf_organize", "PDF 页面整理", "合并、拆分、重排与旋转本机 PDF 页面", ToolCategory.OFFICE),
        page("image_compress", "图片压缩转换", "等比缩放，转 JPEG / PNG / WebP，实测体积后保存", ToolCategory.IMAGE),
        page("image_ocr", "图片文字识别", "本机识别中文和拉丁文字，复制、编辑或导出文本", ToolCategory.IMAGE),
        page("image_edit", "图片编辑与扫描", "裁剪、旋转、增强、局部打码和手动四角校正", ToolCategory.IMAGE),
        page("batch_rename", "批量重命名", "预览改名规则、检查冲突后安全重命名本机文件", ToolCategory.OFFICE),
        page("text_compare", "文本比较", "逐行对比新增和删除，忽略选项、行号及可复制报告", ToolCategory.TEXT),
        page("image_stitch", "图片拼接", "多图排序，横拼或竖拼，调整间距后导出", ToolCategory.IMAGE),
        page("image_watermark", "图片水印", "给照片添加重复文字水印，另存新图片", ToolCategory.IMAGE),
        page("image_split", "九宫格切图", "选择照片切成九块，打包 ZIP 保存或分享", ToolCategory.IMAGE),
        page("pdf_images", "图片转 PDF", "照片和截图排序后合成多页 A4 PDF", ToolCategory.OFFICE),
        page("pdf_viewer", "PDF 阅读", "打开本机 PDF，逐页阅读并导出当前页 PNG", ToolCategory.OFFICE),
        page("notes", "便签", "本机保存、搜索、置顶、编辑、归档和导出", ToolCategory.OFFICE),
        page("todo", "待办清单", "保存任务、完成和重新打开，归档及导出备份", ToolCategory.OFFICE),
        page("draw_lots", "抽签", "维护候选名单，随机抽取并保存最近结果", ToolCategory.OFFICE),
        page("habit_tracker", "打卡", "按日期打卡与补签，记录连续天数和本机历史", ToolCategory.OFFICE),
        page("timetable", "课表", "按星期与周次安排课程，支持单双周和时间冲突提示", ToolCategory.OFFICE),
        page("ledger", "记账", "本机记录收入支出，按月查看结余和分类汇总", ToolCategory.OFFICE),
        page("stopwatch", "秒表", "开始、暂停、分圈和复制圈速，切后台继续计时", ToolCategory.OFFICE),
        page("scoreboard", "计分板", "自定义双方名称、加减分、撤销和新一局", ToolCategory.OFFICE),
        page("spirit_level", "水平仪", "实时横纵倾角、气泡水平与当前平面校准", ToolCategory.DEVICE),
        page("storage_manager", "储存空间", "占用分类、阅读缓存与临时结果清理，保留个人内容", ToolCategory.DEVICE),
        page("markdown_editor", "Markdown 编辑器", "离线编辑、格式预览、导入并导出 Markdown 与 HTML", ToolCategory.OFFICE),
        page("pdf_text", "PDF 文字提取", "按页提取 PDF 文字层，复制或导出 TXT", ToolCategory.OFFICE),
        page("image_metadata", "图片信息与隐私", "查看尺寸、格式和 EXIF，以新副本移除元数据", ToolCategory.IMAGE),
        page("compass", "指南针", "磁北方位、方向锁定和传感器校准提示", ToolCategory.DEVICE),
        page("screen_ruler", "屏幕直尺", "厘米刻度、双游标与实体尺校准", ToolCategory.DEVICE),
        page("device_info", "设备信息", "查看系统、屏幕、内存、存储、电池和传感器", ToolCategory.DEVICE)
    )
}
