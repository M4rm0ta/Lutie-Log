package com.example.lutielog.ui.screen.train

data class PlanSlot(val main: String, val backup: String, val reps: Int, val sets: Int = 3, val rest: Int = 90)
data class RotationDay(val title: String, val slots: List<PlanSlot>)
val rotationDays = listOf(
    RotationDay("A · 推", listOf(PlanSlot("杠铃卧推", "哑铃卧推", 8), PlanSlot("哑铃侧平举", "器械侧平举", 12))),
    RotationDay("B · 拉", listOf(PlanSlot("引体向上", "助力引体向上", 6), PlanSlot("杠铃划船", "哑铃划船", 8))),
    RotationDay("C · 腿", listOf(PlanSlot("徒手深蹲", "杯式深蹲", 10), PlanSlot("罗马尼亚硬拉", "单腿罗马尼亚硬拉", 8)))
)
fun nextRotation(lastTitle: String?): RotationDay =
    rotationDays[(rotationDays.indexOfFirst { it.title == lastTitle } + 1) % rotationDays.size]
