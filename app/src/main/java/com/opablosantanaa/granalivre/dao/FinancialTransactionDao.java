package com.opablosantanaa.granalivre.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Update;

import com.opablosantanaa.granalivre.entity.FinancialTransaction;
import com.opablosantanaa.granalivre.entity.TransactionType;

import java.time.LocalDate;
import java.util.List;

@Dao
public interface FinancialTransactionDao {
    @Insert
    long insert(FinancialTransaction transaction);

    @Insert
    List<Long> insertAll(List<FinancialTransaction> transactions);

    @Update
    void update(FinancialTransaction transaction);

    @Delete
    void delete(FinancialTransaction transaction);

    @Query("SELECT * FROM transactions WHERE transaction_id = :transactionId")
    LiveData<FinancialTransaction> getById(long transactionId);

    @Query("SELECT * FROM transactions WHERE transaction_id = :transactionId")
    FinancialTransaction findById(long transactionId);

    @Query("SELECT * FROM transactions WHERE user_id = :userId "
            + "AND transaction_date BETWEEN :start AND :end "
            + "ORDER BY transaction_date DESC, transaction_id DESC")
    LiveData<List<FinancialTransaction>> getByUserBetween(long userId, LocalDate start, LocalDate end);

    @Query("SELECT * FROM transactions WHERE account_id = :accountId "
            + "ORDER BY transaction_date DESC, transaction_id DESC")
    LiveData<List<FinancialTransaction>> getByAccount(long accountId);

    @Query("UPDATE transactions SET transaction_paid = 1 WHERE transaction_paid = 0 "
            + "AND card_id IS NOT NULL AND recurrence_id IS NOT NULL AND transaction_date <= :today")
    int settleCardRecurrences(LocalDate today);

    @Query("SELECT * FROM transactions WHERE recurrence_id = :recurrenceId AND transaction_paid = 0 "
            + "ORDER BY transaction_date LIMIT 1")
    FinancialTransaction findOldestPendingByRecurrence(long recurrenceId);

    @Query("SELECT * FROM transactions WHERE transaction_paid = 0 AND user_id = :userId "
            + "ORDER BY transaction_date")
    LiveData<List<FinancialTransaction>> getPending(long userId);

    @Query("SELECT * FROM transactions WHERE transaction_paid = 0 AND user_id = :userId "
            + "AND transaction_type = 'DESPESA' AND card_id IS NULL "
            + "AND transaction_date BETWEEN :start AND :end ORDER BY transaction_date")
    List<FinancialTransaction> findPendingExpensesBetween(long userId, LocalDate start, LocalDate end);

    @Query("SELECT COALESCE(SUM(transaction_amount_cents), 0) FROM transactions "
            + "WHERE user_id = :userId AND transaction_type = :type "
            + "AND transaction_date BETWEEN :start AND :end")
    LiveData<Long> getTotalByTypeBetween(long userId, TransactionType type, LocalDate start, LocalDate end);

    @Query("SELECT COALESCE(SUM(transaction_amount_cents), 0) FROM transactions "
            + "WHERE category_id = :categoryId AND transaction_type = 'DESPESA' "
            + "AND transaction_date BETWEEN :start AND :end")
    LiveData<Long> getExpenseByCategoryBetween(long categoryId, LocalDate start, LocalDate end);

    @Query("SELECT transaction_import_id FROM transactions WHERE account_id = :accountId "
            + "AND transaction_import_id IS NOT NULL")
    List<String> findImportIds(long accountId);

    @Query("SELECT transaction_import_id FROM transactions WHERE card_id = :cardId "
            + "AND transaction_import_id IS NOT NULL")
    List<String> findCardImportIds(long cardId);

    @Query("SELECT * FROM transactions WHERE card_id = :cardId AND transaction_type = 'DESPESA' "
            + "AND invoice_id IS NOT NULL")
    List<FinancialTransaction> findCardCharges(long cardId);

    @Query("SELECT * FROM transactions WHERE account_id = :accountId AND card_id IS NULL "
            + "AND transaction_import_id IS NULL AND transaction_date BETWEEN :start AND :end "
            + "ORDER BY transaction_date, transaction_id")
    List<FinancialTransaction> findUnlinkedBetween(long accountId, LocalDate start, LocalDate end);

    @Query("SELECT COALESCE(SUM(CASE WHEN transaction_type = 'RECEITA' THEN transaction_amount_cents "
            + "ELSE -transaction_amount_cents END), 0) FROM transactions "
            + "WHERE account_id = :accountId AND transaction_paid = 1 AND transaction_date > :date")
    long findNetAfter(long accountId, LocalDate date);
}
