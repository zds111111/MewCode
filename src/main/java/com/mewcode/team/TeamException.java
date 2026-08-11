package com.mewcode.team;

/** Team 领域异常的公共基类。 */
public class TeamException extends RuntimeException {
    public TeamException(String message) {
        super(message);
    }
}
