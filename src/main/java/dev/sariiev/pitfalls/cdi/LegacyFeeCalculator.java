package dev.sariiev.pitfalls.cdi;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;

import java.math.BigDecimal;

/**
 * PITFALL #15: this bean is never injected; it is only looked up programmatically
 * (e.g. {@code CDI.current().select(...)} from a plugin). Without @Unremovable,
 * ArC would delete it at BUILD time and the lookup would fail at runtime.
 */
@ApplicationScoped
@Unremovable
public class LegacyFeeCalculator implements PaymentFeeCalculator {

    @Override
    public BigDecimal fee(BigDecimal amount) {
        return amount.multiply(new BigDecimal("0.015"));
    }
}
