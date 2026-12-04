package dev.sariiev.pitfalls.cdi;

import jakarta.enterprise.context.ApplicationScoped;

import java.math.BigDecimal;

/**
 * PITFALL #15, the broken variant: not injected anywhere and not @Unremovable,
 * so Quarkus removes it at build time. CdiPitfallsTest proves the lookup fails.
 */
@ApplicationScoped
public class ForgottenFeeCalculator implements PaymentFeeCalculator {

    @Override
    public BigDecimal fee(BigDecimal amount) {
        return BigDecimal.ONE;
    }
}
