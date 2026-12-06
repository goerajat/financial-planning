package rg.financialplanning.web.dto;

import java.util.LinkedHashMap;
import java.util.Map;

import rg.financialplanning.model.YearlySummary;

/** One projected year, flattened for the web client's results table. */
public class YearlySummaryDTO {
    public int year;
    public double totalIncome;
    public double totalExpenses;
    public double totalSocialSecurity;
    public double totalTaxes;
    public double totalWithdrawals;
    public double rmdWithdrawals;
    public double deficit;
    public double qualifiedAssets;
    public double nonQualifiedAssets;
    public double rothAssets;
    public double cash;
    public double realEstate;
    public double lifeInsuranceCash;
    public double mortgageBalance;
    public double mortgagePayment;
    public double mortgageInterest;
    public double mortgagePrincipal;
    public double mortgageRepayment;
    public double healthPremiums;
    public double irmaaSurcharge;
    public double totalAssets;
    public double netWorth;
    /** Per insured person: the death benefit in force and the cash value of their policies. */
    public Map<String, Double> deathBenefit = new LinkedHashMap<>();
    public Map<String, Double> insuredCashValue = new LinkedHashMap<>();
    /** Every death benefit together, and what the heirs would inherit if both insured people died this year. */
    public double totalDeathBenefit;
    public double estateNetWorth;

    public static YearlySummaryDTO from(YearlySummary s) {
        YearlySummaryDTO d = new YearlySummaryDTO();
        d.year = s.year();
        d.totalIncome = s.totalIncome();
        d.totalExpenses = s.totalExpenses();
        d.totalSocialSecurity = s.totalSocialSecurity();
        d.totalTaxes = s.totalTaxes();
        d.totalWithdrawals = s.totalWithdrawals();
        d.rmdWithdrawals = s.rmdWithdrawals();
        d.deficit = s.deficit();
        d.qualifiedAssets = s.qualifiedAssets();
        d.nonQualifiedAssets = s.nonQualifiedAssets();
        d.rothAssets = s.rothAssets();
        d.cash = s.cash();
        d.realEstate = s.realEstate();
        d.lifeInsuranceCash = s.lifeInsuranceCash();
        d.mortgageBalance = s.mortgageBalance();
        d.mortgagePayment = s.mortgagePayment();
        d.mortgageInterest = s.mortgageInterest();
        d.mortgagePrincipal = s.mortgagePrincipal();
        d.mortgageRepayment = s.mortgageRepayment();
        d.healthPremiums = s.healthPremiums();
        d.irmaaSurcharge = s.irmaaSurcharge();
        d.totalAssets = s.totalAssets();
        d.netWorth = s.netWorth();
        for (String name : s.insuredNames()) {
            d.deathBenefit.put(name, s.deathBenefit(name));
            d.insuredCashValue.put(name, s.insuredCashValue(name));
        }
        d.totalDeathBenefit = s.totalDeathBenefit();
        d.estateNetWorth = s.estateNetWorth();
        return d;
    }
}
