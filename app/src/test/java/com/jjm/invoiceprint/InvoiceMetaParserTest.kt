package com.jjm.invoiceprint

import com.jjm.invoiceprint.pdf.InvoiceMetaParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InvoiceMetaParserTest {

    @Test
    fun parsesMotorVehicleInvoiceText() {
        val text = """
            电子发票（机动车销售统一发票） 发票号码：26132000004251881461
            开票日期：2026年12月19日
            购买方名称 刘法明 13282819640821559X
            价 税 合 计 肆仟叁佰圆整 小写 4300
            销货单位名称 保定阔途商贸有限公司 电话 13931358871
            不 含 税 价 小写 4257.43
        """.trimIndent()
        val meta = InvoiceMetaParser.parse(text, "刘法明_数电票（机动车销售统一发票）_26132000004251881461.pdf")
        assertEquals("26132000004251881461", meta.invoiceNumber)
        assertEquals("2026-12-19", meta.issueDate)
        assertEquals("4300.00", meta.amount)
        assertEquals("刘法明", meta.buyer)
        assertEquals("保定阔途商贸有限公司", meta.seller)
        assertEquals("机动车销售统一发票", meta.documentType)
    }

    @Test
    fun toleratesSpacesBetweenChineseCharacters() {
        val text = """
            电子发票 （机动车销售 统 一发票 ） 发 票 号码：26132000004250687326
            开票 日期：2026年12月19日
            购 买 方 名称 李 玉川 132436195502094214
            价 税 合 计 伍仟圆整 小写 5000.00
        """.trimIndent()
        val meta = InvoiceMetaParser.parse(text, "李玉川_数电票（机动车销售统一发票）_26132000004250687326.pdf")
        assertEquals("26132000004250687326", meta.invoiceNumber)
        assertEquals("2026-12-19", meta.issueDate)
        assertEquals("5000.00", meta.amount)
        assertEquals("李玉川", meta.buyer)
    }

    @Test
    fun fallsBackToFileNameWhenTextHasNoMetadata() {
        val meta = InvoiceMetaParser.parse("", "白英杰_数电票（机动车销售统一发票）_26132000004242538306.pdf")
        assertEquals("26132000004242538306", meta.invoiceNumber)
        assertEquals("白英杰", meta.buyer)
        assertEquals("机动车销售统一发票", meta.documentType)
        assertNull(meta.issueDate)
        assertNull(meta.amount)
    }

    @Test
    fun prefersTaxIncludedAmountNearTotalLabel() {
        val text = "价 税 合 计 肆仟叁佰圆整 小写 4300.00 不含税价 小写 9999.99"
        val meta = InvoiceMetaParser.parse(text, "x.pdf")
        assertEquals("4300.00", meta.amount)
    }

    @Test
    fun usesLargestLowerAmountWhenTotalLabelMissing() {
        val text = "小写 4257.43 小写 4,300.00"
        val meta = InvoiceMetaParser.parse(text, "x.pdf")
        assertEquals("4300.00", meta.amount)
    }

    @Test
    fun doesNotUseBuyerLabelAsBuyerName() {
        val text = "购买方名称\n统一社会信用代码/纳税人识别号"
        val meta = InvoiceMetaParser.parse(text, "张三_数电票（电子发票（普通发票））_12345678901234567890.pdf")
        assertEquals("张三", meta.buyer)
        assertEquals("电子发票（普通发票）", meta.documentType)
    }
}
