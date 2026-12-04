package dev.sariiev.pitfalls.tx;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

/** Separate bean, so its @Transactional joins the caller's transaction (TxType.REQUIRED). */
@ApplicationScoped
public class FraudCheck {

    @Transactional
    public void verify(String reference) {
        throw new IllegalStateException("Fraud suspected for " + reference);
    }
}
