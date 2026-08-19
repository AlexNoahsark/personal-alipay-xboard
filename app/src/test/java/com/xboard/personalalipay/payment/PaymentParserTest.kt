package com.xboard.personalalipay.payment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaymentParserTest {

    @Test
    fun `支付宝成功收款20点07元 returns 2007 cents`() {
        assertEquals(2007L, PaymentParser.parseAmountCents("支付宝成功收款20.07元"))
    }

    @Test
    fun `成功收款 0点01 元 with spaces returns 1 cent`() {
        assertEquals(1L, PaymentParser.parseAmountCents("成功收款 0.01 元"))
    }

    @Test
    fun `收款到账100点00元 returns 10000 cents`() {
        assertEquals(10000L, PaymentParser.parseAmountCents("收款到账100.00元"))
    }

    @Test
    fun `收款 20点07 元 plain keyword with spaces returns 2007 cents`() {
        assertEquals(2007L, PaymentParser.parseAmountCents("收款 20.07 元"))
    }

    @Test
    fun `收款到账20点07元 returns 2007 cents`() {
        assertEquals(2007L, PaymentParser.parseAmountCents("收款到账20.07元"))
    }

    @Test
    fun `收款成功 keyword returns amount`() {
        assertEquals(500L, PaymentParser.parseAmountCents("收款成功5.00元"))
    }

    @Test
    fun `integer amount without decimals is treated as whole yuan`() {
        assertEquals(500L, PaymentParser.parseAmountCents("收款到账5元"))
    }

    @Test
    fun `single decimal digit is treated as jiao`() {
        // 20.1 元 = 20 元 1 角 = 2010 分
        assertEquals(2010L, PaymentParser.parseAmountCents("成功收款20.1元"))
    }

    @Test
    fun `付款20点07元 outgoing payment must not be parsed as income`() {
        assertNull(PaymentParser.parseAmountCents("付款20.07元"))
    }

    @Test
    fun `消费20点07元 consumption must not be parsed as income`() {
        assertNull(PaymentParser.parseAmountCents("消费20.07元"))
    }

    @Test
    fun `扣款 deduction must not be parsed as income`() {
        assertNull(PaymentParser.parseAmountCents("已扣款15.50元"))
    }

    @Test
    fun `还款 repayment must not be parsed as income`() {
        assertNull(PaymentParser.parseAmountCents("信用卡还款300.00元"))
    }

    @Test
    fun `marketing notification without amount pattern returns null`() {
        assertNull(PaymentParser.parseAmountCents("双十一大促，快来领取你的专属红包吧"))
    }

    @Test
    fun `balance change notification without receive keyword returns null`() {
        assertNull(PaymentParser.parseAmountCents("您的余额已变动，当前余额100.00元"))
    }

    @Test
    fun `blank or null text returns null`() {
        assertNull(PaymentParser.parseAmountCents(""))
        assertNull(PaymentParser.parseAmountCents(null))
    }

    @Test
    fun `combined title and text still finds the receipt amount`() {
        val combined = "支付宝 | 到账通知 | 你已成功收款20.07元 | 你已成功收款20.07元"
        assertEquals(2007L, PaymentParser.parseAmountCents(combined))
    }

    @Test
    fun `outgoing phrase followed by a genuine receipt phrase still finds the receipt`() {
        val combined = "你向张三付款10.00元 | 李四向你成功收款20.07元"
        assertEquals(2007L, PaymentParser.parseAmountCents(combined))
    }
}
