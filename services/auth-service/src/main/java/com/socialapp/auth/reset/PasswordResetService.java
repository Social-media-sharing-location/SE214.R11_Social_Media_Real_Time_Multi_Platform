package com.socialapp.auth.reset;
import com.socialapp.auth.entity.AccountStatus;
import com.socialapp.auth.repository.AccountRepository;
import com.socialapp.auth.repository.RefreshTokenRepository;
import com.socialapp.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Locale;
@Service
@RequiredArgsConstructor
public class PasswordResetService {
    private static final SecureRandom RANDOM=new SecureRandom();
    private final AccountRepository accounts;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordResetOtpRepository otps;
    private final PasswordEncoder encoder;
    private final PasswordResetPolicy policy;
    private final SmtpOtpDelivery mail;
    private final Clock passwordResetClock;

    @Transactional
    public void request(String email) {
        configured();
        var account=accounts.findByEmailForUpdate(email.trim());
        if (account.isEmpty() || account.get().getStatus()!=AccountStatus.ACTIVE) return;
        String id=account.get().getId();
        var previous=otps.findById(id);
        var now=passwordResetClock.instant();
        // One email per configured validity window; repeat requests cannot reset the failure budget.
        if (previous.isPresent() && previous.get().getExpiresAt().isAfter(now)) return;
        String code=String.format(Locale.ROOT,"%06d",RANDOM.nextInt(1_000_000));
        var row=previous.orElseGet(PasswordResetOtp::new);
        row.setAccountId(id); row.setCodeHash(encoder.encode(code));
        row.setExpiresAt(now.plus(policy.getOtpTtl())); row.setFailedAttempts(0); row.setUsed(false);
        otps.saveAndFlush(row);
        mail.send(account.get().getEmail(),code,row.getExpiresAt());
    }

    @Transactional(noRollbackFor=OtpRejectedException.class)
    public void reset(String email,String code,String newPassword) {
        configured();
        if (newPassword==null || newPassword.isBlank() || newPassword.length()<8 || newPassword.getBytes(StandardCharsets.UTF_8).length>72)
            throw new ApiException(HttpStatus.BAD_REQUEST,"Mật khẩu cần ít nhất 8 ký tự và tối đa 72 byte UTF-8");
        var account=accounts.findByEmailForUpdate(email.trim());
        if (account.isEmpty() || account.get().getStatus()!=AccountStatus.ACTIVE) throw invalid();
        var row=otps.findById(account.get().getId()).orElseThrow(this::invalid);
        if (row.isUsed() || !row.getExpiresAt().isAfter(passwordResetClock.instant())) throw invalid();
        if (row.getFailedAttempts()>=policy.getMaxAttempts()) throw limited();
        if (code==null || !encoder.matches(code,row.getCodeHash())) {
            row.setFailedAttempts(row.getFailedAttempts()+1); otps.saveAndFlush(row);
            if (row.getFailedAttempts()>=policy.getMaxAttempts()) throw limited();
            throw invalid();
        }
        if (encoder.matches(newPassword,account.get().getPasswordHash()))
            throw new ApiException(HttpStatus.BAD_REQUEST,"Mật khẩu mới phải khác mật khẩu hiện tại");
        account.get().setPasswordHash(encoder.encode(newPassword));
        accounts.saveAndFlush(account.get()); row.setUsed(true); otps.saveAndFlush(row);
        refreshTokens.revokeAllForAccount(account.get().getId());
    }
    private void configured() {
        if (!policy.ready() || !mail.ready()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"Chức năng đặt lại mật khẩu chưa được cấu hình đầy đủ");
    }
    private OtpRejectedException invalid() { return new OtpRejectedException(HttpStatus.BAD_REQUEST); }
    private OtpRejectedException limited() { return new OtpRejectedException(HttpStatus.TOO_MANY_REQUESTS); }
}
