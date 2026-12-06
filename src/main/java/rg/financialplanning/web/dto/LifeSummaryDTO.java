package rg.financialplanning.web.dto;

import java.util.ArrayList;
import java.util.List;

/** The projection with its estate figures and the assumptions behind them, for the Life Insurance tab. */
public class LifeSummaryDTO {
    public List<String> assumptions = new ArrayList<>();
    public List<YearlySummaryDTO> years = new ArrayList<>();
}
