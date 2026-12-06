package rg.financialplanning.life;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * One projection of a policy's values by calendar year, as an insurer's
 * inforce illustration gives them: the accumulated (cash) value and the death
 * benefit at the end of each year. A policy may hold several, one active.
 */
public record LifeForecast(long id, String name, String note, boolean active, List<Year> years) {

    public record Year(int year, double cashValue, double deathBenefit) {}

    public LifeForecast {
        List<Year> sorted = new ArrayList<>(years == null ? List.of() : years);
        sorted.sort(Comparator.comparingInt(Year::year));
        years = List.copyOf(sorted);
    }

    public boolean isEmpty() {
        return years.isEmpty();
    }

    public int firstYear() {
        return years.isEmpty() ? 0 : years.get(0).year();
    }

    public int lastYear() {
        return years.isEmpty() ? 0 : years.get(years.size() - 1).year();
    }

    /** The row for the year, held at the first row before the table starts and at the last row after it ends. */
    public Year at(int year) {
        if (years.isEmpty()) return null;
        Year chosen = years.get(0);
        for (Year y : years) {
            if (y.year() > year) break;
            chosen = y;
        }
        return chosen;
    }

    public double cashValue(int year) {
        Year y = at(year);
        return y == null ? 0 : y.cashValue();
    }

    public double deathBenefit(int year) {
        Year y = at(year);
        return y == null ? 0 : y.deathBenefit();
    }

    public LifeForecast withActive(boolean value) {
        return new LifeForecast(id, name, note, value, years);
    }
}
