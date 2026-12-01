package com.opablosantanaa.granalivre.repository;

import static com.opablosantanaa.granalivre.repository.ValidationException.require;

import android.content.Context;

import com.opablosantanaa.granalivre.database.AppDatabase;
import com.opablosantanaa.granalivre.domain.DefaultCategories;
import com.opablosantanaa.granalivre.domain.InvoiceCalculator;
import com.opablosantanaa.granalivre.domain.ParcelTag;
import com.opablosantanaa.granalivre.domain.SalaryPlanner;
import com.opablosantanaa.granalivre.domain.ofx.CategorySuggester;
import com.opablosantanaa.granalivre.domain.ofx.OfxStatement;
import com.opablosantanaa.granalivre.domain.ofx.OfxTransaction;
import com.opablosantanaa.granalivre.entity.Card;
import com.opablosantanaa.granalivre.entity.Category;
import com.opablosantanaa.granalivre.entity.FinancialTransaction;
import com.opablosantanaa.granalivre.entity.Installment;
import com.opablosantanaa.granalivre.entity.Invoice;
import com.opablosantanaa.granalivre.entity.InvoiceStatus;
import com.opablosantanaa.granalivre.entity.Recurrence;
import com.opablosantanaa.granalivre.entity.TransactionType;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

public class StatementImportRepository extends BaseRepository {
    public static final String ADJUSTMENT_DESCRIPTION = "Ajuste de saldo (extrato)";

    static final int MATCH_WINDOW_DAYS = 5;

    public enum Block { NONE, IMPORTED, CHARGE_DUPLICATE, CREDIT, PAID_INVOICE }

    public static final class Row {
        public final OfxTransaction source;
        public final Block block;
        public final boolean duplicate;
        public Long categoryId;
        public boolean selected;
        public FinancialTransaction match;
        public ParcelTag parcel;
        public boolean skipped;

        Row(OfxTransaction source, Block block, Long categoryId) {
            this.source = source;
            this.block = block;
            this.duplicate = block != Block.NONE;
            this.categoryId = categoryId;
            this.selected = !duplicate;
        }

        public TransactionType type() {
            return source.isIncome() ? TransactionType.RECEITA : TransactionType.DESPESA;
        }

        public boolean links() {
            return match != null && !selected && !duplicate && !skipped;
        }
    }

    public static final class Preview {
        public final List<Row> rows;
        public final long balanceNowCents;
        public final Long balanceAtLedgerCents;

        Preview(List<Row> rows, long balanceNowCents, Long balanceAtLedgerCents) {
            this.rows = rows;
            this.balanceNowCents = balanceNowCents;
            this.balanceAtLedgerCents = balanceAtLedgerCents;
        }

        public long selectedNet(LocalDate until) {
            long net = 0;
            for (Row row : rows) {
                if (row.duplicate) continue;
                if (until != null && row.source.date.isAfter(until)) continue;
                boolean settlesPending = row.links() && !row.match.isTransaction_paid();
                if (!row.selected && !settlesPending) continue;
                net += row.source.amountCents;
            }
            return net;
        }

        public int matchedCount() {
            int count = 0;
            for (Row row : rows) if (row.match != null && !row.duplicate) count++;
            return count;
        }

        public int linkCount() {
            int count = 0;
            for (Row row : rows) if (row.links()) count++;
            return count;
        }
    }

    public static final class Result {
        public final int imported;
        public final int linked;
        public final int skipped;
        public final long adjustmentCents;

        Result(int imported, int linked, int skipped, long adjustmentCents) {
            this.imported = imported;
            this.linked = linked;
            this.skipped = skipped;
            this.adjustmentCents = adjustmentCents;
        }
    }

    private final TransactionRules rules;

    public StatementImportRepository(Context context) {
        this(AppDatabase.getInstance(context), AppDatabase.databaseWriteExecutor, mainThreadExecutor());
    }

    public StatementImportRepository(AppDatabase database, Executor backgroundExecutor, Executor callbackExecutor) {
        super(database, backgroundExecutor, callbackExecutor);
        rules = new TransactionRules(database);
    }

    private long balanceAt(long accountId, LocalDate date) {
        long now = database.accountDao().findBalance(accountId);
        if (date == null) return now;
        return now - database.financialTransactionDao().findNetAfter(accountId, date)
                - database.transferDao().findNetAfter(accountId, date)
                + database.invoiceDao().findPaidAfter(accountId, date)
                + database.goalDao().findReservedAfter(accountId, date);
    }

    private Map<String, Long> categoryIds(long userId, TransactionType type) {
        Map<String, Long> ids = new HashMap<>();
        for (Category c : database.categoryDao().findByUser(userId)) {
            if (c.getCategory_type() == type && c.getCategory_parent_id() == null) {
                ids.put(c.getCategory_name(), c.getCategory_id());
            }
        }
        return ids;
    }

    public void preview(long userId, long accountId, OfxStatement statement, RepositoryCallback<Preview> callback) {
        execute(() -> {
            require(!statement.creditCard, "Este arquivo é uma fatura de cartão. Importe pela opção Fatura.");
            rules.requireOwnAccount(userId, accountId);
            Set<String> existing = new HashSet<>(database.financialTransactionDao().findImportIds(accountId));
            Map<String, Long> expense = categoryIds(userId, TransactionType.DESPESA);
            Map<String, Long> income = categoryIds(userId, TransactionType.RECEITA);
            List<Row> rows = new ArrayList<>();
            for (OfxTransaction t : statement.transactions) {
                String name = CategorySuggester.suggest(t.description, t.isIncome());
                Map<String, Long> ids = t.isIncome() ? income : expense;
                Long categoryId = name == null ? null : ids.get(name);
                if (categoryId == null) categoryId = ids.get(DefaultCategories.fallbackName(
                        t.isIncome() ? TransactionType.RECEITA : TransactionType.DESPESA));
                rows.add(new Row(t, existing.contains(t.importId) ? Block.IMPORTED : Block.NONE, categoryId));
            }
            matchExisting(accountId, rows);
            Long atLedger = statement.ledgerBalanceCents == null ? null
                    : balanceAt(accountId, statement.ledgerBalanceDate);
            return new Preview(rows, database.accountDao().findBalance(accountId), atLedger);
        }, callback);
    }

    public void previewCard(long userId, long cardId, OfxStatement statement, RepositoryCallback<Preview> callback) {
        execute(() -> {
            require(statement.creditCard, "Este arquivo é um extrato de conta. Importe pela opção Extrato.");
            Card card = rules.requireOwnCard(userId, cardId);
            return new Preview(cardRows(userId, card, statement.transactions), 0, null);
        }, callback);
    }

    public void commitCard(long userId, long cardId, List<Row> rows, RepositoryCallback<Result> callback) {
        execute(() -> database.runInTransaction(() -> {
            Card card = rules.requireOwnCard(userId, cardId);
            List<OfxTransaction> sources = new ArrayList<>();
            for (Row row : rows) sources.add(row.source);
            List<Row> fresh = cardRows(userId, card, sources);
            int imported = 0;
            int skipped = 0;
            for (int i = 0; i < rows.size(); i++) {
                Row row = rows.get(i);
                if (!row.selected) continue;
                if (fresh.get(i).block != Block.NONE) {
                    skipped++;
                    continue;
                }
                ParcelTag parcel = fresh.get(i).parcel;
                if (parcel != null && parcel.remaining() > 1) {
                    insertRemainingParcels(userId, cardId, row, parcel);
                } else {
                    FinancialTransaction t = new FinancialTransaction();
                    t.setUser_id(userId);
                    t.setCard_id(cardId);
                    t.setTransaction_type(TransactionType.DESPESA);
                    t.setTransaction_amount_cents(Math.abs(row.source.amountCents));
                    t.setTransaction_description(row.source.description);
                    t.setTransaction_date(row.source.date);
                    t.setTransaction_paid(true);
                    t.setCategory_id(row.categoryId);
                    t.setTransaction_import_id(row.source.importId);
                    rules.prepare(t);
                    database.financialTransactionDao().insert(t);
                }
                imported++;
            }
            require(imported > 0 || skipped > 0, "Nenhum lançamento selecionado");
            return new Result(imported, 0, skipped, 0);
        }), callback);
    }

    private void insertRemainingParcels(long userId, long cardId, Row row, ParcelTag parcel) {
        long cents = Math.abs(row.source.amountCents);
        int count = parcel.remaining();
        LocalDate today = LocalDate.now();
        Installment installment = new Installment();
        installment.setUser_id(userId);
        installment.setInstallment_description(parcel.base);
        installment.setInstallment_total_cents(cents * count);
        installment.setInstallment_count(count);
        installment.setInstallment_first_date(row.source.date);
        List<FinancialTransaction> parcels = new ArrayList<>(count);
        for (int k = 0; k < count; k++) {
            int number = parcel.number + k;
            FinancialTransaction t = new FinancialTransaction();
            t.setUser_id(userId);
            t.setCard_id(cardId);
            t.setTransaction_type(TransactionType.DESPESA);
            t.setTransaction_amount_cents(cents);
            t.setTransaction_description(parcel.base + " (" + number + "/" + parcel.total + ")");
            t.setTransaction_date(row.source.date.plusMonths(k));
            t.setTransaction_paid(!t.getTransaction_date().isAfter(today));
            t.setTransaction_installment_number(number);
            t.setCategory_id(row.categoryId);
            if (k == 0) t.setTransaction_import_id(row.source.importId);
            rules.prepare(t);
            parcels.add(t);
        }
        database.installmentDao().insertWithParcels(installment, parcels);
    }

    static int chargeSign(List<OfxTransaction> transactions) {
        int negative = 0;
        int positive = 0;
        for (OfxTransaction t : transactions) {
            if (t.amountCents < 0) negative++;
            else positive++;
        }
        return negative >= positive ? -1 : 1;
    }

    private static String chargeKey(LocalDate dueDate, long cents) {
        return dueDate + "|" + cents;
    }

    private List<Row> cardRows(long userId, Card card, List<OfxTransaction> source) {
        long cardId = card.getCard_id();
        Set<String> imported = new HashSet<>(database.financialTransactionDao().findCardImportIds(cardId));
        Map<Long, Invoice> invoices = new HashMap<>();
        Map<String, Integer> charges = new HashMap<>();
        for (FinancialTransaction t : database.financialTransactionDao().findCardCharges(cardId)) {
            Invoice invoice = invoices.computeIfAbsent(t.getInvoice_id(), database.invoiceDao()::findById);
            if (invoice == null) continue;
            charges.merge(chargeKey(invoice.getInvoice_due_date(), t.getTransaction_amount_cents()), 1, Integer::sum);
        }
        Map<String, Long> expense = categoryIds(userId, TransactionType.DESPESA);
        Long fallback = expense.get(DefaultCategories.fallbackName(TransactionType.DESPESA));
        int sign = chargeSign(source);
        List<Row> rows = new ArrayList<>();
        for (OfxTransaction t : source) {
            long cents = Math.abs(t.amountCents);
            boolean charge = Long.signum(t.amountCents) == sign;
            OfxTransaction normalized = new OfxTransaction(t.importId, t.type, t.date, charge ? -cents : cents,
                    t.description);
            Block block;
            if (!charge) {
                block = Block.CREDIT;
            } else if (imported.contains(t.importId)) {
                block = Block.IMPORTED;
            } else {
                YearMonth month = InvoiceCalculator.referenceMonth(t.date, card.getCard_closing_day());
                Invoice invoice = database.invoiceDao().findByCardAndMonth(cardId, month);
                LocalDate due = invoice != null ? invoice.getInvoice_due_date()
                        : InvoiceCalculator.dueDate(month, card.getCard_closing_day(), card.getCard_due_day());
                String key = chargeKey(due, cents);
                Integer left = charges.get(key);
                if (invoice != null && invoice.getInvoice_status() == InvoiceStatus.PAGA) {
                    block = Block.PAID_INVOICE;
                } else if (left != null && left > 0) {
                    charges.put(key, left - 1);
                    block = Block.CHARGE_DUPLICATE;
                } else {
                    block = Block.NONE;
                }
            }
            ParcelTag parcel = charge ? ParcelTag.parse(t.description) : null;
            String name = CategorySuggester.suggest(parcel == null ? t.description : parcel.base, false);
            Long categoryId = name == null ? null : expense.get(name);
            Row row = new Row(normalized, block, categoryId == null ? fallback : categoryId);
            row.parcel = parcel;
            rows.add(row);
        }
        return rows;
    }

    private void matchExisting(long accountId, List<Row> rows) {
        LocalDate first = null;
        LocalDate last = null;
        for (Row row : rows) {
            if (row.duplicate) continue;
            if (first == null || row.source.date.isBefore(first)) first = row.source.date;
            if (last == null || row.source.date.isAfter(last)) last = row.source.date;
        }
        if (first == null) return;
        LocalDate start = first.minusDays(MATCH_WINDOW_DAYS);
        LocalDate end = last.plusDays(MATCH_WINDOW_DAYS);
        List<FinancialTransaction> candidates = new ArrayList<>(
                database.financialTransactionDao().findUnlinkedBetween(accountId, start, end));
        Set<Long> open = new HashSet<>();
        for (FinancialTransaction t : candidates) {
            if (!t.isTransaction_paid() && t.getRecurrence_id() != null) open.add(t.getRecurrence_id());
        }
        for (Recurrence recurrence : database.recurrenceDao().getAllActive()) {
            if (recurrence.getAccount_id() == null || recurrence.getAccount_id() != accountId) continue;
            if (open.contains(recurrence.getRecurrence_id())) continue;
            LocalDate next = RecurrenceRepository.nextUnsettled(recurrence);
            if (next == null || next.isBefore(start) || next.isAfter(end)) continue;
            candidates.add(RecurrenceGenerator.buildTransaction(recurrence, next));
        }
        List<long[]> pairs = new ArrayList<>();
        for (int r = 0; r < rows.size(); r++) {
            Row row = rows.get(r);
            if (row.duplicate) continue;
            for (int c = 0; c < candidates.size(); c++) {
                FinancialTransaction t = candidates.get(c);
                if (t.getTransaction_type() != row.type()
                        || t.getTransaction_amount_cents() != Math.abs(row.source.amountCents)) continue;
                long days = Math.abs(ChronoUnit.DAYS.between(t.getTransaction_date(), row.source.date));
                if (days > MATCH_WINDOW_DAYS) continue;
                pairs.add(new long[]{days * 2 + (t.getRecurrence_id() == null ? 1 : 0), r, c});
            }
        }
        pairs.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0])
                : a[1] != b[1] ? Long.compare(a[1], b[1]) : Long.compare(a[2], b[2]));
        Set<Long> used = new HashSet<>();
        for (long[] pair : pairs) {
            Row row = rows.get((int) pair[1]);
            if (row.match != null || used.contains(pair[2])) continue;
            row.match = candidates.get((int) pair[2]);
            row.selected = false;
            used.add(pair[2]);
        }
    }

    private FinancialTransaction openOccurrence(FinancialTransaction upcoming, long accountId) {
        Long recurrenceId = upcoming.getRecurrence_id();
        Recurrence stored = recurrenceId == null ? null : database.recurrenceDao().findById(recurrenceId);
        if (stored == null || !stored.isRecurrence_active()
                || stored.getAccount_id() == null || stored.getAccount_id() != accountId) return null;
        LocalDate next = RecurrenceRepository.nextUnsettled(stored);
        if (next == null || !next.equals(upcoming.getTransaction_date())) return null;
        stored.setRecurrence_last_generated_date(next);
        database.recurrenceDao().update(stored);
        return RecurrenceGenerator.buildTransaction(stored, next);
    }

    public void commit(long userId, long accountId, List<Row> rows, Long ledgerCents, LocalDate ledgerDate,
                       boolean reconcile, RepositoryCallback<Result> callback) {
        execute(() -> database.runInTransaction(() -> {
            rules.requireOwnAccount(userId, accountId);
            long balanceBeforeImport = database.accountDao().findBalance(accountId);
            Set<String> existing = new HashSet<>(database.financialTransactionDao().findImportIds(accountId));
            int imported = 0;
            int linked = 0;
            int skipped = 0;
            List<String> linkedIds = new ArrayList<>();
            for (Row row : rows) {
                if (row.links()) {
                    boolean upcoming = row.match.getTransaction_id() == 0;
                    FinancialTransaction t = existing.contains(row.source.importId) ? null
                            : upcoming ? openOccurrence(row.match, accountId)
                            : database.financialTransactionDao().findById(row.match.getTransaction_id());
                    if (t == null || t.getAccount_id() == null || t.getAccount_id() != accountId
                            || t.getTransaction_import_id() != null) {
                        skipped++;
                        continue;
                    }
                    t.setTransaction_import_id(row.source.importId);
                    if (!t.isTransaction_paid()) {
                        t.setTransaction_paid(true);
                        t.setTransaction_date(row.source.date);
                    }
                    rules.prepare(t);
                    if (upcoming) database.financialTransactionDao().insert(t);
                    else database.financialTransactionDao().update(t);
                    existing.add(row.source.importId);
                    linkedIds.add(row.source.importId);
                    linked++;
                    continue;
                }
                if (!row.selected) continue;
                if (existing.contains(row.source.importId)) {
                    skipped++;
                    continue;
                }
                FinancialTransaction t = new FinancialTransaction();
                t.setUser_id(userId);
                t.setAccount_id(accountId);
                t.setTransaction_type(row.type());
                t.setTransaction_amount_cents(Math.abs(row.source.amountCents));
                t.setTransaction_description(row.source.description);
                t.setTransaction_date(row.source.date);
                t.setTransaction_paid(true);
                t.setCategory_id(row.categoryId);
                t.setTransaction_import_id(row.source.importId);
                rules.prepare(t);
                database.financialTransactionDao().insert(t);
                existing.add(row.source.importId);
                imported++;
            }
            long adjustment = 0;
            if (reconcile && ledgerCents != null) {
                LocalDate date = ledgerDate == null ? LocalDate.now() : ledgerDate;
                adjustment = balanceBeforeImport - database.accountDao().findBalance(accountId);
                StringBuilder adjustmentKey = new StringBuilder(SalaryPlanner.ADJUSTMENT_PREFIX).append(date).append(':')
                        .append(ledgerCents);
                for (Row row : rows) {
                    if (row.selected && !row.duplicate) adjustmentKey.append(':').append(row.source.importId);
                }
                for (String id : linkedIds) adjustmentKey.append(":link:").append(id);
                String adjustmentId = adjustmentKey.toString();
                if (adjustment != 0 && !existing.contains(adjustmentId)) {
                    FinancialTransaction t = new FinancialTransaction();
                    t.setUser_id(userId);
                    t.setAccount_id(accountId);
                    t.setTransaction_type(adjustment > 0 ? TransactionType.RECEITA : TransactionType.DESPESA);
                    t.setTransaction_amount_cents(Math.abs(adjustment));
                    t.setTransaction_description(ADJUSTMENT_DESCRIPTION);
                    t.setTransaction_date(date);
                    t.setTransaction_paid(true);
                    t.setTransaction_import_id(adjustmentId);
                    rules.prepare(t);
                    database.financialTransactionDao().insert(t);
                    existing.add(adjustmentId);
                } else {
                    adjustment = 0;
                }
            }
            require(imported > 0 || linked > 0 || adjustment != 0 || skipped > 0, "Nenhum lançamento selecionado");
            return new Result(imported, linked, skipped, adjustment);
        }), callback);
    }
}
