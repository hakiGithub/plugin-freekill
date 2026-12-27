package com.gameplatform.plugin.freekill.exception;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.extension.exception.DuplicateExtensionException;
import com.gameplatform.plugin.extension.exception.ExtensionNotFoundException;
import com.gameplatform.plugin.extension.exception.OptimisticLockException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * FreeKill 插件统一异常处理：兜底转 {@code Result} 信封
 *
 * <p>注意 {@link IllegalArgumentException} 的语义在本插件里被赋予了特殊含义：
 * 它<b>是</b>命令注入防护的拒绝方式（白名单校验失败、含换行、动词不在白名单、
 * 未确认「会踢人」）。所以这条路径必须返回 400 且把原因原样透出，
 * 让运维一眼看出「是安全策略拒了」，而不是「插件崩了」。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@RestControllerAdvice
public class FkExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleBadRequest(IllegalArgumentException e) {
        log.warn("FreeKill 请求被拒绝: {}", e.getMessage());
        return Result.fail(e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    public Result<Void> handleBadGateway(IllegalStateException e) {
        // 通道层失败（UDP 超时、docker attach/script 失败、容器不在跑）
        log.warn("FreeKill 通道调用失败: {}", e.getMessage());
        return Result.fail(e.getMessage());
    }

    @ExceptionHandler(ExtensionNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<Void> handleNotFound(ExtensionNotFoundException e) {
        return Result.fail("资源不存在: " + e.getMessage());
    }

    @ExceptionHandler(DuplicateExtensionException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<Void> handleDuplicate(DuplicateExtensionException e) {
        return Result.fail("资源已存在: " + e.getMessage());
    }

    @ExceptionHandler(OptimisticLockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<Void> handleOptimisticLock(OptimisticLockException e) {
        return Result.fail("数据已被他人修改，请刷新后重试");
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleUnexpected(Exception e) {
        log.error("FreeKill 插件接口异常", e);
        return Result.fail("插件内部错误: " + e.getMessage());
    }
}
