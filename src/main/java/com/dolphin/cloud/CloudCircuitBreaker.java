package com.dolphin.cloud;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * 云 API 出站轻量熔断器(单实例、按目标网关)。
 *
 * <p>状态机:{@code CLOSED → OPEN → HALF_OPEN → CLOSED/OPEN}。
 * <ul>
 *   <li>连续失败(连接失败/超时/5xx)达到阈值 → OPEN,期间所有请求<b>快速失败</b>;</li>
 *   <li>OPEN 超过 {@code open-duration} → HALF_OPEN,只放行一个探测请求;</li>
 *   <li>探测成功 → CLOSED 并清零;失败 → 立即重新 OPEN。</li>
 * </ul>
 *
 * <p>4xx 不计为失败:请求已抵达网关且语义被明确拒绝,继续熔断只会掩盖调用方错误。
 * 写操作同样受熔断保护——网关整体不可用时不应继续提交写请求。
 */
final class CloudCircuitBreaker {

    enum State {
        CLOSED, OPEN, HALF_OPEN
    }

    /** 熔断打开时的快速失败异常:调用方无需等待网络超时 */
    static final class CircuitOpenException extends IllegalStateException {
        CircuitOpenException(String message) {
            super(message);
        }
    }

    private final boolean enabled;
    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;

    private State state = State.CLOSED;
    private int consecutiveFailures;
    private Instant openedAt;
    private boolean halfOpenProbeInFlight;

    private CloudCircuitBreaker(boolean enabled, int failureThreshold, Duration openDuration, Clock clock) {
        this.enabled = enabled;
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openDuration = openDuration;
        this.clock = clock;
    }

    static CloudCircuitBreaker disabled() {
        return new CloudCircuitBreaker(false, 1, Duration.ZERO, Clock.systemUTC());
    }

    static CloudCircuitBreaker of(boolean enabled, int failureThreshold, Duration openDuration, Clock clock) {
        return new CloudCircuitBreaker(enabled, failureThreshold, openDuration, clock);
    }

    /** 请求前许可:OPEN 未到期直接快速失败;HALF_OPEN 只允许一个探测 */
    synchronized void acquire() {
        if (!enabled) {
            return;
        }
        Instant now = Instant.now(clock);
        if (state == State.OPEN) {
            if (now.isBefore(openedAt.plus(openDuration))) {
                throw new CircuitOpenException("云 API 熔断中(连续失败 " + consecutiveFailures
                        + " 次,剩余 " + Math.max(0, Duration.between(now, openedAt.plus(openDuration)).toSeconds())
                        + "s):拒绝出站请求,避免雪崩");
            }
            state = State.HALF_OPEN;
            halfOpenProbeInFlight = true;
            return;
        }
        if (state == State.HALF_OPEN) {
            if (halfOpenProbeInFlight) {
                throw new CircuitOpenException("云 API 半开探测中:仅放行一个探测请求");
            }
            halfOpenProbeInFlight = true;
        }
    }

    /** HTTP 响应返回后记录:5xx 视为失败,其余(含 4xx)视为网关健康 */
    synchronized void onResponse(int status) {
        if (!enabled) {
            return;
        }
        if (status >= 500) {
            recordFailure();
        } else {
            recordSuccess();
        }
    }

    /** 无响应(连接失败/超时)记录失败 */
    synchronized void onNetworkFailure() {
        if (!enabled) {
            return;
        }
        recordFailure();
    }

    private void recordSuccess() {
        state = State.CLOSED;
        consecutiveFailures = 0;
        openedAt = null;
        halfOpenProbeInFlight = false;
    }

    private void recordFailure() {
        halfOpenProbeInFlight = false;
        if (state == State.HALF_OPEN) {
            open();
            return;
        }
        consecutiveFailures++;
        if (consecutiveFailures >= failureThreshold) {
            open();
        }
    }

    private void open() {
        state = State.OPEN;
        openedAt = Instant.now(clock);
    }

    /** 仅测试/指标使用 */
    synchronized State state() {
        return state;
    }
}
