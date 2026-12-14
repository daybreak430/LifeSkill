package com.lifeskill.app.model

// 示例只声明内容和绑定，使用与模型回复相同的编解码、渲染及状态保存路径。
internal object LinkedExperiments {
    val growth = run {
        val principal = ExperimentParameter("principal", "本金", "元", 1000.0, 20000.0, 500.0, 5000.0)
        val rate = ExperimentParameter("rate", "年利率", "%", 0.0, 10.0, .5, 5.0, 1)
        val years = ExperimentParameter("years", "年限", "年", 0.0, 16.0, 1.0, 10.0)
        val total = ExperimentOutput("total", "期末金额", "元", "principal*pow(1+rate/100,years)", 2)
        val gain = ExperimentOutput("gain", "累计收益", "元", "total-principal", 2)
        TeachingExperiment("annualGrowth", "年复利曲线", "每年计息一次，不追加投入。点选曲线比较不同年份的收益。",
            listOf(principal, rate, years), listOf(total, gain),
            layout = ExperimentLayout(listOf(
                listOf(ExperimentCell.Metric(total), ExperimentCell.Metric(gain)),
                listOf(ExperimentCell.Curve(years, total)),
                listOf(ExperimentCell.Control(years)),
                listOf(ExperimentCell.Control(principal), ExperimentCell.Control(rate)),
            )))
    }

    val profit = run {
        val price = ExperimentParameter("price", "单价", "元", 10.0, 50.0, 1.0, 30.0)
        val cost = ExperimentParameter("cost", "单位成本", "元", 5.0, 35.0, 1.0, 20.0)
        val volume = ExperimentParameter("volume", "销量", "件", 0.0, 120.0, 10.0, 50.0)
        val profit = ExperimentOutput("profit", "利润", "元", "(price-cost)*volume-500")
        TeachingExperiment("shopProfit", "商品利润模拟器", "固定成本为 500 元。改变销量，找到保本点。",
            listOf(price, cost, volume), listOf(profit),
            layout = ExperimentLayout(listOf(
                listOf(ExperimentCell.Metric(profit)),
                listOf(ExperimentCell.Control(price), ExperimentCell.Control(cost)),
                listOf(ExperimentCell.Control(volume, stepped = true)),
                listOf(ExperimentCell.Curve(volume, profit)),
            ), ExperimentFeedback(profit, 0.0, "收入尚未覆盖成本", "收入已覆盖全部成本")))
    }

    val parabola = run {
        val input = ExperimentParameter("x", "自变量 x", "", -4.0, 4.0, .5, 2.0, 1)
        val factor = ExperimentParameter("a", "系数 a", "", .5, 3.0, .5, 1.0, 1)
        val shift = ExperimentParameter("c", "常数 c", "", -5.0, 5.0, 1.0, 0.0)
        val result = ExperimentOutput("y", "函数值 y", "", "a*x*x+c", 2)
        TeachingExperiment("parabola", "二次函数曲线", "y = ax² + c。改变 a 和 c，观察开口与顶点。",
            listOf(factor, shift, input), listOf(result),
            layout = ExperimentLayout(listOf(
                listOf(ExperimentCell.Control(factor), ExperimentCell.Control(shift)),
                listOf(ExperimentCell.Curve(input, result)),
                listOf(ExperimentCell.Control(input), ExperimentCell.Metric(result)),
            )))
    }
}
