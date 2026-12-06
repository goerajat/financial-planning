package rg.financialplanning.calculator;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.*;

public class SsaEarningsParserTest {

    @Test
    public void readsTheCopiedEarningsTable() {
        String text = "Work Year\tTaxed Social Security Earnings\tTaxed Medicare Earnings\r\n"
                + "2026\tNot yet recorded\tNot yet recorded\r\n"
                + "2025\t$12,345\t$23,456\r\n"
                + "1999\t$800\t$800\n"
                + "\n";
        Map<Integer, Double> m = SsaEarningsParser.parse(text);
        assertEquals(Map.of(1999, 800.0, 2025, 12_345.0), m);
    }

    @Test
    public void acceptsCommaSeparatedAndBareNumbers() {
        Map<Integer, Double> m = SsaEarningsParser.parse("2010,\"$1,234\",\"$2,000\"\n2011 5000 6000");
        assertEquals(1_234.0, m.get(2010), 0.0);
        assertEquals(5_000.0, m.get(2011), 0.0);
    }

    @Test
    public void nothingFromText() {
        assertTrue(SsaEarningsParser.parse("hello").isEmpty());
        assertTrue(SsaEarningsParser.parse(null).isEmpty());
    }
}
