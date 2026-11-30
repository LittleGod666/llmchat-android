package com.example.llmchat.ui.compaction

/** diff 行类型 */
enum class DiffLineType { UNCHANGED, ADDED, REMOVED }

/** diff 行 */
data class DiffLine(
    val type: DiffLineType,
    val text: String
)

/**
 * 行级 LCS diff（自写，契约 §6「任选两条做简单 diff 对比」）。
 * 输出按「旧 → 新」顺序：相同行 UNCHANGED，旧独有行 REMOVED，新独有行 ADDED。
 */
fun diffLines(old: String, new: String): List<DiffLine> {
    val a = old.lines()
    val b = new.lines()
    val n = a.size
    val m = b.size
    // LCS 动态规划表
    val dp = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) {
        for (j in m - 1 downTo 0) {
            dp[i][j] = if (a[i] == b[j]) {
                dp[i + 1][j + 1] + 1
            } else {
                maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
    }
    val out = ArrayList<DiffLine>(n + m)
    var i = 0
    var j = 0
    while (i < n && j < m) {
        when {
            a[i] == b[j] -> {
                out += DiffLine(DiffLineType.UNCHANGED, a[i]); i++; j++
            }
            dp[i + 1][j] >= dp[i][j + 1] -> {
                out += DiffLine(DiffLineType.REMOVED, a[i]); i++
            }
            else -> {
                out += DiffLine(DiffLineType.ADDED, b[j]); j++
            }
        }
    }
    while (i < n) { out += DiffLine(DiffLineType.REMOVED, a[i]); i++ }
    while (j < m) { out += DiffLine(DiffLineType.ADDED, b[j]); j++ }
    return out
}
