package com.example.companionmod.entity.skill;

/** Outcome returned by ticking a {@link CompanionSkill}. */
public record SkillResult(Status status, String reason) {
    public enum Status {
        RUNNING,
        SUCCESS,
        FAILED
    }

    public SkillResult {
        if (status == null) throw new IllegalArgumentException("status must not be null");
        reason = reason == null ? "" : reason;
    }

    public static SkillResult running() {
        return new SkillResult(Status.RUNNING, "");
    }

    public static SkillResult success() {
        return new SkillResult(Status.SUCCESS, "");
    }

    public static SkillResult success(String detail) {
        return new SkillResult(Status.SUCCESS, detail);
    }

    public static SkillResult fail(String reason) {
        return new SkillResult(Status.FAILED, reason);
    }

    public boolean isDone() {
        return status != Status.RUNNING;
    }

    public boolean succeeded() {
        return status == Status.SUCCESS;
    }

    public boolean failed() {
        return status == Status.FAILED;
    }
}
