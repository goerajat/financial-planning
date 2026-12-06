package rg.financialplanning.web.dto;

/** One year of a person's Social Security earnings record. */
public class EarningsYearDTO {
    private int year;
    private double amount;

    public EarningsYearDTO() {
    }

    public EarningsYearDTO(int year, double amount) {
        this.year = year;
        this.amount = amount;
    }

    public int getYear() {
        return year;
    }

    public void setYear(int year) {
        this.year = year;
    }

    public double getAmount() {
        return amount;
    }

    public void setAmount(double amount) {
        this.amount = amount;
    }
}
