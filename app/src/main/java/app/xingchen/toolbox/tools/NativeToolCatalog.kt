package app.xingchen.toolbox.tools

/** Real Android workflows from the original office / image / device plan. */
object NativeToolCatalog {
    private fun page(id: String, title: String, subtitle: String, category: ToolCategory) =
        ToolSpec(id, title, subtitle, category, emptyList(), listOf(ToolAction("open", "打开")), nativePage = true)

    val tools = listOf(
        page("image_compress", "图片压缩", "选照片、调整尺寸与 JPEG 质量，预览后保存或分享", ToolCategory.IMAGE),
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
        page("device_info", "设备信息", "查看系统、屏幕、内存、存储、电池和传感器", ToolCategory.DEVICE)
    )
}
