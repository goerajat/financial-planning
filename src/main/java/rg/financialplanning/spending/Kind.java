package rg.financialplanning.spending;

/** What a bank or card line is, decided from its wording before any category. */
public enum Kind {
    /** Money spent with a merchant. */
    PURCHASE,
    /** Money a merchant gave back. */
    REFUND,
    /** A payment to a credit card. */
    PAYMENT,
    /** Money moved between accounts. */
    TRANSFER,
    /** Zelle, Venmo and the like: money to or from a person. */
    P2P,
    /** Pay, benefits, wires in and other money earned. */
    INCOME,
    /** Interest the bank paid. */
    INTEREST,
    /** A bank or card fee, or interest charged. */
    FEE,
    /** A checking debit that paid a mortgage or other loan. */
    LOAN_PAYMENT,
    /** The interest part of a loan payment, from the servicer's own history. */
    LOAN_INTEREST,
    /** The principal part of a loan payment, or a prepayment: money moved onto the balance sheet, not spent. */
    LOAN_PRINCIPAL,
    /** The escrow part of a loan payment: tax and insurance paid through the servicer. */
    LOAN_ESCROW
}
