package com.autopilot.app.tools

import com.autopilot.app.data.ToolResult
import com.autopilot.app.visual.ChartSpec
import com.autopilot.app.visual.TableSpec
import com.autopilot.app.visual.ViewSpec
import com.autopilot.app.visual.VisualException
import org.json.JSONObject

/**
 * 聊天内可视化工具：AI 通过 ui.table / ui.chart / ui.view 生成表格、图表和多种信息视图。
 * 工具本身不保存状态；完整数据由 ChatActivity 在 onToolResult 中规范化并随消息持久化（uiBlock 字段）。
 */
object UiTools {

    fun registerAll() {
        ToolRegistry.register(TableTool)
        ToolRegistry.register(ChartTool)
        ToolRegistry.register(ViewTool)
    }

    private object TableTool : Tool {
        override val id = "ui.table"
        override val name = "绘制表格"
        override val category = "聊天内可视化"
        override val desc = "在聊天记录里直接绘制一张表格卡片（随会话保存、自动适配深浅色，直接完整展示全部内容）。" +
            "适用于用户要求“画表格/做成表格/整理成表/对比清单/排个榜”，或数据有多行多列、用文字排会乱时。" +
            "写法：columns 是列名 JSON 字符串数组；rows 是二维 JSON 数组（每格是字符串或数字）；align 可选 left/center/right；" +
            "highlight_rows 可选，从 0 开始的行号数组；footer 可选表注。" +
            "示例：title=\"2026年各月销量\"，columns=[\"月份\",\"销量\",\"同比\"]，rows=[[\"1月\",120,\"+12%\"],[\"2月\",150,\"+25%\"],[\"3月\",98,\"-8%\"]]，highlight_rows=[1]。" +
            "限制：最多 12 列、150 行、单格 500 字；更多数据请拆成多张表。" +
            "调用成功后卡片已经显示，不要再把整张表用文字或 Markdown 重复一遍，只用一两句话说明结论。"
        override val params = listOf(
            ToolParam("title", "标题（可选）", ParamType.TEXT, "如：2026 年各月销量"),
            ToolParam("subtitle", "副标题（可选）", ParamType.TEXT, "如：数据来源：运营月报"),
            ToolParam("columns", "列名（JSON 字符串数组，必填）", ParamType.TEXTAREA, "[\"月份\",\"销量\",\"同比\"]", required = true),
            ToolParam("rows", "行数据（JSON 二维数组，必填）", ParamType.TEXTAREA, "[[\"1月\",120,\"+12%\"],[\"2月\",150,\"+25%\"]]", required = true),
            ToolParam("align", "列对齐（可选）", ParamType.TEXT, "JSON 数组，元素 left/center/right，如 [\"left\",\"right\",\"right\"]"),
            ToolParam("highlight_rows", "高亮行（可选）", ParamType.TEXT, "从 0 开始的行号数组，如 [0,2]"),
            ToolParam("footer", "表注（可选）", ParamType.TEXT, "显示在表格下方的小字说明")
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            return try {
                val spec = TableSpec.parse(p)
                val title = if (spec.title.isBlank()) "" else "《${spec.title}》"
                ToolResult.ok("已绘制表格$title（${spec.columns.size} 列 × ${spec.rows.size} 行）。卡片已显示在聊天中；请用一两句话说明关键发现，不要重复整张表。")
            } catch (e: VisualException) {
                ToolResult.fail("表格参数有误：${e.message}")
            } catch (e: Exception) {
                ToolResult.fail("绘制表格失败：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private object ChartTool : Tool {
        override val id = "ui.chart"
        override val name = "绘制图表"
        override val category = "聊天内可视化"
        override val desc = "在聊天记录里直接绘制图表卡片（随会话保存、自动适配深浅色，直接完整展示）。" +
            "支持：line 折线图、area 面积图、bar 柱状图、stacked_bar 堆叠柱状图、hbar 横向柱状图、pie 饼图、donut 环形图、scatter 散点图、radar 雷达图。" +
            "写法：labels 是分类/X 轴标签 JSON 数组；series 是数据系列 JSON 数组，每项 {\"name\":\"系列名\",\"values\":[数值,...]}；" +
            "scatter 用 {\"name\":\"系列名\",\"points\":[[x,y],...]}；pie/donut 只放一个系列；radar 的 values 数量要和 labels 一致且不能为负。" +
            "示例（柱状图）：type=\"bar\"，labels=[\"1月\",\"2月\",\"3月\"]，series=[{\"name\":\"销量\",\"values\":[120,150,98]},{\"name\":\"利润\",\"values\":[30,40,22]}]，unit=\"万元\"。" +
            "示例（饼图）：type=\"pie\"，labels=[\"线上\",\"门店\",\"渠道\"]，series=[{\"name\":\"占比\",\"values\":[55,30,15]}]，unit=\"%\"。" +
            "限制：labels 最多 60 个、系列最多 10 个、每个系列最多 240 个点；点太多时先聚合或只取重点。" +
            "调用成功后不要再用文字重复整份数据，只说明关键趋势或对比。"
        override val params = listOf(
            ToolParam("type", "图表类型（必填）", ParamType.TEXT, "line / area / bar / stacked_bar / hbar / pie / donut / scatter / radar", required = true),
            ToolParam("title", "标题（可选）", ParamType.TEXT, "如：2026 年各月销量趋势"),
            ToolParam("subtitle", "副标题（可选）", ParamType.TEXT, "如：数据来源：运营月报"),
            ToolParam("labels", "分类/X 轴标签（JSON 字符串数组；除散点图外必填）", ParamType.TEXTAREA, "[\"1月\",\"2月\",\"3月\"]"),
            ToolParam("series", "数据系列（JSON 数组，必填）", ParamType.TEXTAREA, "[{\"name\":\"销量\",\"values\":[120,150,98]}]", required = true),
            ToolParam("x_label", "X 轴说明（可选）", ParamType.TEXT, "如：月份"),
            ToolParam("y_label", "Y 轴说明（可选）", ParamType.TEXT, "如：销量"),
            ToolParam("unit", "数值单位（可选）", ParamType.TEXT, "如：万元、%、人"),
            ToolParam("show_values", "是否显示数值标签", ParamType.BOOLEAN, "true / false，默认 true；数据密集时可设 false"),
            ToolParam("show_legend", "是否显示图例", ParamType.BOOLEAN, "true / false，默认 true")
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            return try {
                val spec = ChartSpec.parse(p)
                val title = if (spec.title.isBlank()) "" else "《${spec.title}》"
                ToolResult.ok("已绘制${chartTypeName(spec.type)}$title（${spec.labels.size} 个分类、${spec.series.size} 个系列）。卡片已显示在聊天中；请用一两句话说明关键趋势或对比，不要重复整份数据。")
            } catch (e: VisualException) {
                ToolResult.fail("图表参数有误：${e.message}")
            } catch (e: Exception) {
                ToolResult.fail("绘制图表失败：${e.message ?: e.javaClass.simpleName}")
            }
        }

        private fun chartTypeName(t: String): String = when (t) {
            "line" -> "折线图"
            "area" -> "面积图"
            "bar" -> "柱状图"
            "stacked_bar" -> "堆叠柱状图"
            "hbar" -> "横向柱状图"
            "pie" -> "饼图"
            "donut" -> "环形图"
            "scatter" -> "散点图"
            "radar" -> "雷达图"
            else -> "图表"
        }
    }

    private object ViewTool : Tool {
        override val id = "ui.view"
        override val name = "绘制信息视图"
        override val category = "聊天内可视化"
        override val desc = "在聊天记录里直接绘制信息视图卡片（随会话保存、自动适配深浅色，直接完整展示）。type 可选：" +
            "metric 指标卡：items=[{\"label\":\"总销量\",\"value\":\"12.8万\",\"unit\":\"件\",\"delta\":\"+12.5%\",\"trend\":\"up\",\"hint\":\"同比去年\"}]（最多 12 个）；" +
            "progress 进度条：items=[{\"label\":\"项目进度\",\"value\":72,\"max\":100,\"unit\":\"%\",\"note\":\"预计周五完成\"}]（最多 15 项）；" +
            "steps 步骤条：items=[{\"title\":\"需求确认\",\"desc\":\"确认范围\",\"status\":\"done\"},{\"title\":\"开发\",\"status\":\"current\"},{\"title\":\"测试\",\"status\":\"todo\"}]；" +
            "timeline 时间线：items=[{\"time\":\"09:00\",\"title\":\"需求评审\",\"desc\":\"确认第一版范围\",\"tag\":\"完成\",\"tone\":\"good\"}]；" +
            "compare 对比卡（必须 2 项）：items=[{\"title\":\"方案 A\",\"subtitle\":\"价格优先\",\"badge\":\"推荐\",\"points\":[{\"text\":\"便宜 20%\",\"tone\":\"good\"},{\"text\":\"速度慢\",\"tone\":\"bad\"}]},{\"title\":\"方案 B\",\"points\":[\"性能更好\",\"价格高\"]}]；" +
            "flow 流程图：items=[{\"id\":\"a\",\"text\":\"开始\",\"next\":[\"b\"],\"tone\":\"accent\"},{\"id\":\"b\",\"text\":\"处理数据\",\"next\":[\"c\"]},{\"id\":\"c\",\"text\":\"结束\",\"tone\":\"good\"}]（不能有环）；" +
            "mindmap 思维导图：items={\"text\":\"年度计划\",\"children\":[{\"text\":\"学习\",\"children\":[{\"text\":\"英语\"},{\"text\":\"算法\"}]},{\"text\":\"健身\"}]}。" +
            "tone 可填 good/bad/warn/info/neutral（flow 还支持 accent/purple/cyan）；steps 的 status 可填 done/current/todo。" +
            "调用成功后卡片已经显示，不要再用文字重复整份内容。"
        override val params = listOf(
            ToolParam("type", "视图类型（必填）", ParamType.TEXT, "metric / progress / steps / timeline / compare / flow / mindmap", required = true),
            ToolParam("title", "标题（可选）", ParamType.TEXT, "如：本周项目进展"),
            ToolParam("subtitle", "副标题（可选）", ParamType.TEXT, "如：截至 12 月 30 日"),
            ToolParam("items", "数据（JSON，结构随 type 变化，必填）", ParamType.TEXTAREA, "详见工具说明；如 metric 用 [{...}]，mindmap 用根节点 {...}", required = true)
        )

        override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult {
            return try {
                val spec = ViewSpec.parse(p)
                val title = if (spec.title.isBlank()) "" else "《${spec.title}》"
                ToolResult.ok("已绘制${spec.typeLabel()}视图$title（${spec.summary()}）。卡片已显示在聊天中；请用一两句话说明重点，不要重复整份内容。")
            } catch (e: VisualException) {
                ToolResult.fail("视图参数有误：${e.message}")
            } catch (e: Exception) {
                ToolResult.fail("绘制视图失败：${e.message ?: e.javaClass.simpleName}")
            }
        }
    }
}
