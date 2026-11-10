package com.javboss.android.data.subtitle

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 番号匹配规则（批量补齐用）。
 *
 * 规则：候选标题里「字母+数字」与番号完全一致 → 命中；
 * 多了 1~2 个字母后缀也认（SONE-448S / IPZZ-725C）；
 * 多出数字不算（SONE-4480 ≠ SONE-448），避免误匹配别的番号。
 */
class SubtitleMatchTest {

    @Test
    fun exactAndVariantForms() {
        assertTrue(SubtitleFill.matchesCode("SONE-448", "SONE-448"))
        assertTrue(SubtitleFill.matchesCode("SONE 448 chs", "SONE-448"))
        assertTrue(SubtitleFill.matchesCode("SONE448.srt", "SONE-448"))
        assertTrue(SubtitleFill.matchesCode("SONE-448.zh-cn(by transub)", "SONE-448"))
    }

    @Test
    fun letterSuffixIsAccepted() {
        // 用户反馈：候选是 SONE-448S，实际就是这部片
        assertTrue(SubtitleFill.matchesCode("SONE-448S", "SONE-448"))
        assertTrue(SubtitleFill.matchesCode("SONE-448S.zh.srt", "SONE-448"))
        assertTrue(SubtitleFill.matchesCode("IPZZ-725-C", "IPZZ-725"))
        assertTrue(SubtitleFill.matchesCode("IPZZ-725C", "IPZZ-725"))
    }

    @Test
    fun digitSuffixIsRejected() {
        assertFalse(SubtitleFill.matchesCode("SONE-4480", "SONE-448"))
        assertFalse(SubtitleFill.matchesCode("JUR-8970", "JUR-897"))
    }

    @Test
    fun unrelatedTitlesAreRejected() {
        assertFalse(SubtitleFill.matchesCode("MIUM-571", "MIUM-1427"))
        assertFalse(SubtitleFill.matchesCode("2019_Ausser Kontrolle - Halt", "CEMD-908"))
        assertFalse(SubtitleFill.matchesCode("", "CEMD-908"))
    }
}
