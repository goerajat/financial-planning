package rg.financialplanning.life;

import java.util.List;

/**
 * A life insurance policy on one of the plan's people. A whole-life policy
 * carries its values in a forecast; a term policy is a face amount over a span
 * of years; group cover is a face amount in force while the person has wages.
 * Nothing here is an asset of the household except a whole-life policy's cash
 * value: the death benefit matters only to the survivor figure.
 */
public record LifePolicy(long id, String personName, String name, Kind kind, double faceAmount,
                         int startYear, int endYear, String source, List<LifeForecast> forecasts) {

    public enum Kind { WHOLE, TERM, GROUP }

    public LifePolicy {
        forecasts = List.copyOf(forecasts == null ? List.of() : forecasts);
    }

    /** The forecast the projection reads: the one marked active, else the first with rows. */
    public LifeForecast activeForecast() {
        for (LifeForecast f : forecasts) if (f.active() && !f.isEmpty()) return f;
        for (LifeForecast f : forecasts) if (!f.isEmpty()) return f;
        return null;
    }

    /** True when the projection takes this policy's cash value from its forecast rather than from an entry. */
    public boolean hasForecast() {
        return kind == Kind.WHOLE && activeForecast() != null;
    }

    /** True when the aggregator entry with this source is superseded by the forecast. */
    public boolean supersedes(String entrySource) {
        return hasForecast() && source != null && !source.isBlank() && source.equals(entrySource);
    }

    private boolean inForce(int year) {
        if (startYear > 0 && year < startYear) return false;
        if (endYear > 0 && year > endYear) return false;
        return true;
    }

    /** Cash value the household owns at the end of the year; zero for term and group cover. */
    public double cashValue(int year) {
        LifeForecast f = activeForecast();
        if (kind != Kind.WHOLE || f == null || !inForce(year)) return 0;
        return f.cashValue(year);
    }

    /** What the policy pays if the insured dies in the year. */
    public double deathBenefit(int year, boolean hasWages) {
        if (!inForce(year)) return 0;
        return switch (kind) {
            case WHOLE -> {
                LifeForecast f = activeForecast();
                yield f == null ? faceAmount : f.deathBenefit(year);
            }
            case TERM -> faceAmount;
            case GROUP -> hasWages ? faceAmount : 0;
        };
    }
}
