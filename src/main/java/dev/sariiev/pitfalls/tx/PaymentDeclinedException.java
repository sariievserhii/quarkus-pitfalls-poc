package dev.sariiev.pitfalls.tx;

/** A CHECKED exception: by default it does NOT roll back a JTA transaction. */
public class PaymentDeclinedException extends Exception {

    public PaymentDeclinedException(String message) {
        super(message);
    }
}
