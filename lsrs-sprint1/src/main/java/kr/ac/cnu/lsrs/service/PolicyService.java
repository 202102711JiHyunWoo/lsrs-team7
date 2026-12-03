package kr.ac.cnu.lsrs.service;

import kr.ac.cnu.lsrs.domain.*;
import kr.ac.cnu.lsrs.repository.*;
import kr.ac.cnu.lsrs.web.ApiDtos.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.Clock;

@Service
public class PolicyService {
    private final PolicyVersionRepository policies;
    private final AppUserRepository users;
    private final Clock clock;
    public PolicyService(PolicyVersionRepository policies, AppUserRepository users, Clock clock) {
        this.policies = policies; this.users = users; this.clock = clock;
    }
    @Transactional(readOnly = true)
    public PolicyVersion currentEntity() {
        return policies.findFirstByOrderByVersionNoDesc().orElseThrow(() -> new IllegalStateException("Policy not initialized"));
    }
    public PolicyView current() { return PolicyView.of(currentEntity()); }

    private void lockPolicyAnchor() {
        PolicyVersion anchor = policies.findFirstByOrderByVersionNoAsc().orElseThrow();
        policies.findLockedById(anchor.getId()).orElseThrow(BusinessException::missing);
    }
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PolicyView update(long adminId, PolicyUpdateRequest request) {
        AppUser admin = users.findLockedById(adminId).orElseThrow(BusinessException::missing);
        if (admin.getRole() != AppUser.Role.ADMIN || admin.getStatus() != AppUser.Status.ACTIVE)
            throw BusinessException.forbidden("관리자만 정책을 변경할 수 있습니다.");
        lockPolicyAnchor();
        PolicyVersion current = currentEntity();
        if (current.getVersionNo() != request.versionNo())
            throw BusinessException.conflict("POLICY_CHANGED", "다른 관리자가 정책을 변경했습니다. 최신 정책을 다시 확인해 주세요.");
        var values = java.util.Arrays.asList(request.normalMaxMinutes(), request.examMaxMinutes(), request.graceMinutes(), request.noShowThreshold(), request.restrictionDays());
        boolean modeOnly = values.stream().allMatch(java.util.Objects::isNull);
        if (!modeOnly && values.stream().anyMatch(java.util.Objects::isNull))
            throw BusinessException.bad("최대 이용 시간, 입실 유예시간, 노쇼 기준과 제한 기간을 모두 입력해 주세요.");
        int normal = modeOnly ? current.getNormalMaxMinutes() : request.normalMaxMinutes();
        int exam = modeOnly ? current.getExamMaxMinutes() : request.examMaxMinutes();
        int grace = modeOnly ? current.getGraceMinutes() : request.graceMinutes();
        int threshold = modeOnly ? current.getNoShowThreshold() : request.noShowThreshold();
        int days = modeOnly ? current.getRestrictionDays() : request.restrictionDays();
        if (normal < 30 || normal > 1440 || normal % 30 != 0 || exam < 30 || exam > 1440 || exam % 30 != 0)
            throw BusinessException.bad("최대 이용 시간은 30~1440분 범위의 30분 단위로 입력해 주세요.");
        if (grace < 1 || grace > 1440 || threshold < 1 || threshold > 100 || days < 1 || days > 365)
            throw BusinessException.bad("유예시간 1~1440분, 노쇼 기준 1~100회, 제한 기간 1~365일을 입력해 주세요.");
        if (current.getMode() == request.mode() && current.getNormalMaxMinutes() == normal && current.getExamMaxMinutes() == exam &&
                current.getGraceMinutes() == grace && current.getNoShowThreshold() == threshold && current.getRestrictionDays() == days)
            return PolicyView.of(current);
        return PolicyView.of(policies.saveAndFlush(current.nextSettings(request.mode(), normal, exam, grace, threshold, days, clock.instant())));
    }

    /** Backward-compatible mode-only operation; all updates lock the first immutable policy row. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PolicyView changeMode(long adminId, PolicyModeRequest request) {
        AppUser admin = users.findLockedById(adminId).orElseThrow(BusinessException::missing);
        if (admin.getRole() != AppUser.Role.ADMIN || admin.getStatus() != AppUser.Status.ACTIVE)
            throw BusinessException.forbidden("관리자만 정책을 변경할 수 있습니다.");
        lockPolicyAnchor();
        PolicyVersion current = currentEntity();
        if (current.getVersionNo() != request.versionNo())
            throw BusinessException.conflict("POLICY_CHANGED", "다른 관리자가 정책을 변경했습니다. 최신 정책을 다시 확인해 주세요.");
        if (current.getMode() == request.mode()) return PolicyView.of(current);
        return PolicyView.of(policies.saveAndFlush(current.nextMode(request.mode(), clock.instant())));
    }
}
