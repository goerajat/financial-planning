package rg.financialplanning.life;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class IllustrationParserTest {

    /** The PDF's cells one per line, as a text extractor gives them: the first row has a dash for the increase column. */
    private static final String TOKENS = String.join("\n",
            "Calendar", "Year", "Age", "(End Yr)", "Net Cash Flow",
            "2026-27", "40", "9,000", "9,000", "1,200,000", "200,000", "1,200,000", "8,000", "—", "210,000",
            "2027-28", "41", "0", "9,000", "600,000", "205,000", "650,000", "4,000", "11,000", "220,000",
            "*Non-guaranteed values", "Illustration No. X", "2 of 7",
            "2028-29", "42", "0", "9,000", "600,000", "212,000", "660,000", "4,500", "11,500", "230,000");

    @Test
    public void readsTheCurrentScaleColumnsOfAnInforceIllustration() {
        List<LifeForecast.Year> years = IllustrationParser.parse(TOKENS);
        assertEquals(3, years.size());
        assertEquals(2026, years.get(0).year());
        assertEquals("accumulated value, current scale", 210_000, years.get(0).cashValue(), 0.0);
        assertEquals("death benefit, current scale, not guaranteed", 1_200_000, years.get(0).deathBenefit(), 0.0);
        assertEquals(650_000, years.get(1).deathBenefit(), 0.0);
        assertEquals(220_000, years.get(1).cashValue(), 0.0);
        assertEquals("rows split across pages are still read", 2028, years.get(2).year());
    }

    @Test
    public void readsTheSameRowsLaidOutOnOneLineEach() {
        String rows = "2026-27 40 9,000 9,000 1,200,000 200,000 1,200,000 8,000 - 210,000\n"
                + "2027-28 41 0 9,000 600,000 205,000 650,000 4,000 11,000 220,000\n";
        List<LifeForecast.Year> years = IllustrationParser.parse(rows);
        assertEquals(2, years.size());
        assertEquals(220_000, years.get(1).cashValue(), 0.0);
    }

    @Test
    public void readsAPlainYearCashDeathTable() {
        String plain = "year\tcash\tdeath\n2030\t$300,000\t$1,000,000\n2031, 310000, 1000000\n2032 320,000.50 1,000,000\nnot a row\n";
        List<LifeForecast.Year> years = IllustrationParser.parse(plain);
        assertEquals(3, years.size());
        assertEquals(300_000, years.get(0).cashValue(), 0.0);
        assertEquals(1_000_000, years.get(0).deathBenefit(), 0.0);
        assertEquals(320_000.5, years.get(2).cashValue(), 0.0);
    }

    @Test
    public void emptyOrUnrelatedTextGivesNoRows() {
        assertTrue(IllustrationParser.parse(null).isEmpty());
        assertTrue(IllustrationParser.parse("   ").isEmpty());
        assertTrue(IllustrationParser.parse("Policy Values\nPermanent Life Insurance\n$1,200,000").isEmpty());
    }
}
