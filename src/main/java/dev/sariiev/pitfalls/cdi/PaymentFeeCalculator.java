package dev.sariiev.pitfalls.cdi;

import java.math.BigDecimal;

public interface PaymentFeeCalculator {

    BigDecimal fee(BigDecimal amount);
}
