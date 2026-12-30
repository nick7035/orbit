package com.orbit.market.contract;

import java.text.NumberFormat;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.market.contract.WithdrawalRepository.AccountRow;
import com.orbit.market.contract.WithdrawalRepository.MonthRow;
import com.orbit.market.contract.WithdrawalRepository.WithdrawalRow;

/** 수익금 출금 (크몽의 '수익 관리 → 출금 신청'). 지금은 모의라서 신청하면 바로 지급 완료예요 */
@Service
public class WithdrawalService {

    public record AccountView(String bank, String accountNo, String holder) {
    }

    public record WithdrawalView(long id, int amount, String bank, String accountNo, String status,
                                 OffsetDateTime requestedAt, OffsetDateTime paidAt) {
    }

    public record EarningsView(long totalEarned, long totalWithdrawn, long availableAmount, int minAmount,
                               AccountView account, List<WithdrawalView> withdrawals, List<MonthRow> monthly) {
    }

    public record AccountForm(String bank, String accountNo, String holder) {
    }

    private final WithdrawalRepository repo;
    private final int minAmount;

    public WithdrawalService(WithdrawalRepository repo, @Value("${orbit.market.withdraw-min:10000}") int minAmount) {
        this.repo = repo;
        this.minAmount = Math.max(1, minAmount);
    }

    @Transactional(readOnly = true)
    public EarningsView earnings(long userId) {
        return view(userId);
    }

    @Transactional
    public EarningsView saveAccount(long userId, AccountForm f) {
        String bank = clean(f == null ? null : f.bank());
        String no = f == null || f.accountNo() == null ? "" : f.accountNo().replaceAll("[\\s-]", "");
        String holder = clean(f == null ? null : f.holder());
        if (bank == null || bank.length() > 30) {
            throw invalid("은행을 적어 주세요");
        }
        if (!no.matches("\\d{8,20}")) {
            throw invalid("계좌번호는 숫자 8~20자리로 적어 주세요");
        }
        if (holder == null || holder.length() > 50) {
            throw invalid("예금주를 적어 주세요");
        }
        repo.saveAccount(userId, bank, no, holder);
        return view(userId);
    }

    /** 회원 탈퇴 전에 남은 수익금을 모두 출금해요. 최소 출금액보다 적어도 돼요 (탈퇴하면 더 모을 수 없어서예요) */
    @Transactional
    public void withdrawAllForLeave(long userId) {
        withdraw(userId, null, 1);
    }

    @Transactional
    public EarningsView withdraw(long userId, Integer amount) {
        return withdraw(userId, amount, minAmount);
    }

    private EarningsView withdraw(long userId, Integer amount, int minAmount) {
        repo.lockUser(userId);
        AccountRow account = repo.findAccount(userId)
                .orElseThrow(() -> invalid("출금 계좌를 먼저 등록해 주세요"));
        long available = repo.totalEarned(userId) - repo.totalWithdrawn(userId);
        // 한 번에 낼 수 있는 출금은 int 범위까지예요 (합계는 long 이라 21억을 넘어도 괜찮아요)
        long want = amount == null ? Math.min(available, Integer.MAX_VALUE) : amount;
        if (want < minAmount) {
            throw invalid("출금은 " + won(minAmount) + " 부터 할 수 있어요");
        }
        if (want > available) {
            throw invalid("출금 가능액 " + won(Math.max(0, available)) + " 을 넘을 수 없어요");
        }
        repo.insertPaid(userId, (int) want, account);
        return view(userId);
    }

    private EarningsView view(long userId) {
        long earned = repo.totalEarned(userId);
        long withdrawn = repo.totalWithdrawn(userId);
        AccountView account = repo.findAccount(userId).map(a -> new AccountView(a.bank(), mask(a.accountNo()), a.holder())).orElse(null);
        List<WithdrawalView> list = repo.list(userId).stream().map(w -> new WithdrawalView(w.id(), w.amount(), w.bank(),
                mask(w.accountNo()), w.status(), w.requestedAt(), w.paidAt())).toList();
        return new EarningsView(earned, withdrawn, Math.max(0, earned - withdrawn), minAmount, account, list,
                repo.monthlyEarned(userId));
    }

    /** 계좌번호는 화면에 뒤 4자리만 보여줘요 */
    private static String mask(String no) {
        if (no == null || no.length() <= 4) {
            return no;
        }
        return "*".repeat(no.length() - 4) + no.substring(no.length() - 4);
    }

    private static String clean(String v) {
        if (v == null) {
            return null;
        }
        String t = v.strip();
        return t.isEmpty() ? null : t;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.WITHDRAW_INVALID, message);
    }

    private static String won(long amount) {
        return NumberFormat.getNumberInstance(Locale.KOREA).format(amount) + "원";
    }
}
