package com.txnflow.risk;

import com.txnflow.exception.AccountNotFoundException;
import com.txnflow.model.Account;
import com.txnflow.model.FinancialTransaction;
import com.txnflow.repository.AccountRepository;
import com.txnflow.repository.FinancialTransactionRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class RiskFeatureService {
    private final AccountRepository accounts;
    private final FinancialTransactionRepository transactions;

    public RiskFeatureService(AccountRepository accounts, FinancialTransactionRepository transactions) {
        this.accounts = accounts;
        this.transactions = transactions;
    }

    public RiskFeatureVector features(FinancialTransaction transaction, String deviceHash) {
        Account sender = accounts.findById(transaction.senderAccountId()).orElseThrow(AccountNotFoundException::new);
        List<FinancialTransactionRepository.BehaviorRow> history = transactions.recentTransactions(
                transaction.senderAccountId(), transaction.transactionId(), transaction.createdAt());
        Instant at = transaction.createdAt();
        List<FinancialTransactionRepository.BehaviorRow> recent24h = history.stream()
                .filter(row -> !row.createdAt().isBefore(at.minus(Duration.ofHours(24)))).toList();
        long count1h = history.stream()
                .filter(row -> !row.createdAt().isBefore(at.minus(Duration.ofHours(1)))).count();
        long failed24h = recent24h.stream().filter(RiskFeatureService::failed).count();
        long beneficiary24h = recent24h.stream()
                .filter(row -> row.receiverAccountId() == transaction.receiverAccountId()).count();
        long distinctBeneficiaries = recent24h.stream().map(FinancialTransactionRepository.BehaviorRow::receiverAccountId)
                .distinct().count();
        List<Double> successfulLogAmounts = history.stream()
                .filter(row -> "SUCCESS".equals(row.financialStatus())).limit(30)
                .map(row -> Math.log(row.amount().doubleValue())).sorted().toList();
        double historyMedian = successfulLogAmounts.isEmpty() ? 0.0 : median(successfulLogAmounts);
        double robustZ = 0.0;
        double amountRatio = 1.0;
        if (!successfulLogAmounts.isEmpty()) {
            List<Double> deviations = successfulLogAmounts.stream().map(value -> Math.abs(value - historyMedian)).sorted().toList();
            double mad = median(deviations);
            double logAmount = Math.log(transaction.amount().doubleValue());
            robustZ = clamp((logAmount - historyMedian) / Math.max(1.4826 * mad, 0.35), -10, 10);
            amountRatio = transaction.amount().doubleValue() / Math.exp(historyMedian);
        }
        double minutesSince = history.isEmpty() ? 0.0 : Math.max(0.0,
                Duration.between(history.getFirst().createdAt(), at).toMillis() / 60000.0);
        boolean beneficiaryIsNew = history.stream()
                .noneMatch(row -> row.receiverAccountId() == transaction.receiverAccountId());
        boolean deviceIsNew = deviceHash != null && history.stream()
                .filter(row -> row.deviceHash() != null).noneMatch(row -> deviceHash.equals(row.deviceHash()));
        var utc = at.atZone(ZoneOffset.UTC);
        double hour = utc.getHour() + utc.getMinute() / 60.0;
        double ageDays = Math.max(0.0, Duration.between(sender.createdAt(), at).toMillis() / 86400000.0);
        return new RiskFeatureVector(
                Math.log1p(transaction.amount().doubleValue()), amountRatio, robustZ,
                Math.toIntExact(count1h), recent24h.size(), Math.toIntExact(beneficiary24h),
                Math.toIntExact(distinctBeneficiaries), Math.toIntExact(failed24h),
                Math.min(minutesSince, 10080.0), ageDays,
                Math.sin(2 * Math.PI * hour / 24.0), Math.cos(2 * Math.PI * hour / 24.0),
                (hour < 5 || hour >= 23) ? 1 : 0,
                (utc.getDayOfWeek().getValue() >= 6) ? 1 : 0,
                beneficiaryIsNew ? 1 : 0, deviceIsNew ? 1 : 0);
    }

    private static boolean failed(FinancialTransactionRepository.BehaviorRow row) {
        return "FAILED".equals(row.financialStatus()) || "ROLLED_BACK".equals(row.financialStatus());
    }

    private static double median(List<Double> sortedValues) {
        int middle = sortedValues.size() / 2;
        return sortedValues.size() % 2 == 0
                ? (sortedValues.get(middle - 1) + sortedValues.get(middle)) / 2.0
                : sortedValues.get(middle);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
