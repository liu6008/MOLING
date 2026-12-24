package com.autopilot.app.ui

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.autopilot.app.ChatActivity
import com.autopilot.app.core.Disclaimer

class DisclaimerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val ctx = this
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Mono.BG)
        }

        root.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Mono.FG)
            setPadding(Mono.dp(ctx, 20), Mono.dp(ctx, 22), Mono.dp(ctx, 20), Mono.dp(ctx, 16))
            addView(TextView(ctx).apply {
                text = "免责声明与使用协议"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Mono.WHITE)
            })
            addView(TextView(ctx).apply {
                text = "首次使用请完整阅读。点击同意后不再显示；不同意将退出应用。"
                textSize = 12f
                setTextColor(0xFFCCCCCC.toInt())
                setPadding(0, Mono.dp(ctx, 6), 0, 0)
            })
        })

        val scroll = ScrollView(ctx).apply {
            setBackgroundColor(Mono.BG)
            isFillViewport = true
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Mono.dp(ctx, 20), Mono.dp(ctx, 16), Mono.dp(ctx, 20), Mono.dp(ctx, 16))
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun section(title: String, text: String) {
            body.addView(TextView(ctx).apply {
                this.text = title
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Mono.FG)
                setPadding(0, Mono.dp(ctx, 14), 0, Mono.dp(ctx, 4))
            })
            body.addView(TextView(ctx).apply {
                this.text = text
                textSize = 13f
                setLineSpacing(0f, 1.55f)
                setTextColor(Mono.GREY_MID)
            })
        }

        body.addView(TextView(ctx).apply {
            text = "请在使用前逐条阅读。以下条款同时适用于本应用的全部功能、工具与自动化能力。"
            textSize = 13f
            setLineSpacing(0f, 1.55f)
            setTextColor(Mono.FG)
        })

        section("一、用途限定（仅限学习）",
            "本应用（下称「本工具」）仅供个人学习、研究与技术交流使用。严禁将本工具用于任何商业用途、贩卖、转售、出租、分发、代运营、收费服务，或任何直接、间接获利行为。未经开发者书面许可，不得将本工具的全部或部分代码、界面、素材用于商业产品、付费上架、课程售卖、引流变现等营利场景。")

        section("二、第三方权利声明",
            "本工具的界面视觉与素材风格可能参考或涉及第三方作品及权利，包括但不限于微软（Microsoft）及其关联公司的语音合成服务、音色与相关技术。上述权利均归各自权利人所有。\n\n" +
                "本工具为个人非官方项目，与上述公司不存在任何隶属、合作、授权、赞助或背书关系；相关素材仅用于个人学习研究，不主张任何权利，也不代表原权利人的立场。若权利人认为内容不当，请联系删除，开发者将立即配合处理。")

        section("三、AI 生成内容",
            "本工具通过用户自行配置的第三方大模型接口生成内容。生成结果可能不准确、不完整或存在不当表述，不代表开发者观点。用户应对使用、传播生成内容的一切后果负责，并自行遵守所在地法律法规及平台规则。")

        section("四、自动化与设备风险",
            "无障碍、Shizuku、模拟点击/滑动/输入、屏幕读取等功能存在误操作、数据丢失、账号异常、设备故障、被第三方应用或平台限制/封禁的风险。请仅在你自己拥有合法使用权的设备与账号上使用，并自行承担全部风险。")

        section("五、数据与隐私",
            "配置、会话与任务记录保存在本机；API 密钥经加密存储。对话内容会发送至你自行配置的模型接口，由该接口提供方处理。开发者不收集、不上传你的数据，但不对第三方接口的隐私与安全承担责任。")

        section("六、法律责任（后果自负）",
            "用户承诺不利用本工具从事任何违反法律法规、公序良俗或侵犯他人合法权益的行为，包括但不限于诈骗、骚扰、侵犯隐私、绕过平台安全机制、传播违法信息等。\n\n" +
                "因用户使用本工具产生的一切法律责任、经济损失、第三方索赔及其他后果，均由用户自行承担，与开发者无关。开发者不承担任何直接、间接、附带或惩罚性赔偿责任。")

        section("七、免责与无担保",
            "本工具按「现状」提供，不保证无错误、不中断或满足特定用途。开发者可随时修改、暂停或终止部分功能，恕不另行通知。")

        section("八、协议变更与接受",
            "继续使用即视为接受本声明及其后续更新。若不同意，请立即停止使用并卸载本工具。点击下方「我已阅读并同意，自愿承担后果」，即表示你已完整阅读、理解并自愿接受上述全部条款；如未满 18 周岁，请在监护人陪同下阅读并取得同意。")

        body.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(1, Mono.dp(ctx, 18))
        })

        root.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Mono.BG)
            setPadding(Mono.dp(ctx, 20), Mono.dp(ctx, 10), Mono.dp(ctx, 20), Mono.dp(ctx, 18))
            addView(TextView(ctx).apply {
                text = "我已阅读并同意，自愿承担后果"
                textSize = 15f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Mono.WHITE)
                setPadding(0, Mono.dp(ctx, 14), 0, Mono.dp(ctx, 14))
                background = Mono.solid(ctx, Mono.FG, 6)
                setOnClickListener {
                    Disclaimer.accept(ctx)
                    startActivity(Intent(ctx, ChatActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                }
            })
            addView(TextView(ctx).apply {
                text = "我不同意，退出应用"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Mono.FG)
                setPadding(0, Mono.dp(ctx, 13), 0, Mono.dp(ctx, 13))
                background = Mono.box(ctx, Mono.BG, 6, Mono.FG, 1)
                setOnClickListener { exitApp() }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = Mono.dp(ctx, 10) }
            })
        })
        setContentView(root)
    }

    private fun exitApp() {
        finishAffinity()
        android.os.Handler(mainLooper).postDelayed({
            System.exit(0)
        }, 260)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {

    }
}
