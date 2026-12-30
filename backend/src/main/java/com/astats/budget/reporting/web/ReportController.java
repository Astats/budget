package com.astats.budget.reporting.web;

import com.astats.api.ReportsApi;
import com.astats.api.model.CategoryTotal;
import com.astats.api.model.CategoryTotalList;
import com.astats.api.model.MonthlyTotal;
import com.astats.api.model.MonthlyTotalList;
import com.astats.api.model.PeriodTotals;
import com.astats.api.model.PeriodTotalsList;
import com.astats.budget.reporting.internal.ReportService;
import com.astats.budget.shared.DateRange;
import com.astats.budget.shared.Kind;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ReportController implements ReportsApi {

    private final ReportService reports;

    ReportController(ReportService reports) {
        this.reports = reports;
    }

    @Override
    public ResponseEntity<PeriodTotalsList> getTotals(LocalDate dateFrom, LocalDate dateTo) {
        return ResponseEntity.ok(new PeriodTotalsList()
                .items(reports.totals(DateRange.of(dateFrom, dateTo)).stream()
                        .map(totals -> new PeriodTotals()
                                .currency(totals.currency())
                                .income(totals.income().toContractString())
                                .expense(totals.expense().toContractString())
                                .balance(totals.balance().toContractString()))
                        .toList()));
    }

    @Override
    public ResponseEntity<CategoryTotalList> getTotalsByCategory(
            LocalDate dateFrom, LocalDate dateTo, com.astats.api.model.Kind kind) {
        DateRange period = DateRange.of(dateFrom, dateTo);
        return ResponseEntity.ok(new CategoryTotalList()
                .items(reports.byCategory(period, Kind.fromApiValue(kind.getValue())).stream()
                        .map(total -> new CategoryTotal()
                                .categoryId(total.categoryId())
                                .currency(total.currency())
                                .total(total.total().toContractString()))
                        .toList()));
    }

    @Override
    public ResponseEntity<MonthlyTotalList> getMonthlyTotals(String currency, Integer months) {
        return ResponseEntity.ok(new MonthlyTotalList()
                .items(reports.monthly(months, currency).stream()
                        .map(total -> new MonthlyTotal()
                                .month(total.month().toString())
                                .income(total.income().toContractString())
                                .expense(total.expense().toContractString()))
                        .toList()));
    }
}
