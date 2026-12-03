package com.tiny.platform.infrastructure.idempotent.sdk.aspect;

import com.tiny.platform.infrastructure.idempotent.core.context.IdempotentContext;
import com.tiny.platform.infrastructure.idempotent.core.context.IdempotentExecutionContextProvider;
import com.tiny.platform.infrastructure.idempotent.core.engine.IdempotentEngine;
import com.tiny.platform.infrastructure.idempotent.core.key.IdempotentKey;
import com.tiny.platform.infrastructure.idempotent.core.repository.IdempotentBlacklistPolicy;
import com.tiny.platform.infrastructure.idempotent.core.strategy.IdempotentStrategy;
import com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService;
import com.tiny.platform.infrastructure.idempotent.sdk.annotation.Idempotent;
import com.tiny.platform.infrastructure.idempotent.sdk.exception.IdempotentException;
import com.tiny.platform.infrastructure.idempotent.sdk.resolver.IdempotentKeyResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 幂等性切面
 * 
 * <p>拦截标记了 {@link Idempotent} 注解的方法，实现幂等性控制。</p>
 * 
 * @author Auto Generated
 * @since 1.0.0
 */
@Aspect
public class IdempotentAspect {
    
    private static final Logger log = LoggerFactory.getLogger(IdempotentAspect.class);
    
    private static final String IDEMPOTENCY_KEY_HEADER = "X-Idempotency-Key";
    private static final int MIN_KEY_LENGTH = 8;
    private static final int MAX_KEY_LENGTH = 128;
    private static final Pattern IDEMPOTENCY_KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._:-]+$");
    
    private final IdempotentEngine engine;
    private final List<IdempotentKeyResolver> keyResolvers;
    private final IdempotentMetricsService metricsService;
    private final IdempotentBlacklistPolicy blacklistPolicy;
    private final IdempotentExecutionContextProvider executionContextProvider;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();
    
    public IdempotentAspect(IdempotentEngine engine, List<IdempotentKeyResolver> keyResolvers) {
        this(engine, keyResolvers, new IdempotentMetricsService(null), null, IdempotentExecutionContextProvider.none());
    }

    public IdempotentAspect(IdempotentEngine engine, List<IdempotentKeyResolver> keyResolvers,
                            IdempotentMetricsService metricsService) {
        this(engine, keyResolvers, metricsService, null, IdempotentExecutionContextProvider.none());
    }

    public IdempotentAspect(IdempotentEngine engine, List<IdempotentKeyResolver> keyResolvers,
                            IdempotentMetricsService metricsService,
                            IdempotentBlacklistPolicy blacklistPolicy) {
        this(engine, keyResolvers, metricsService, blacklistPolicy, IdempotentExecutionContextProvider.none());
    }

    public IdempotentAspect(IdempotentEngine engine, List<IdempotentKeyResolver> keyResolvers,
                            IdempotentMetricsService metricsService,
                            IdempotentBlacklistPolicy blacklistPolicy,
                            IdempotentExecutionContextProvider executionContextProvider) {
        this.engine = engine;
        this.keyResolvers = keyResolvers != null ? keyResolvers : List.of();
        this.metricsService = metricsService != null ? metricsService : new IdempotentMetricsService(null);
        this.blacklistPolicy = blacklistPolicy;
        this.executionContextProvider = executionContextProvider != null
            ? executionContextProvider : IdempotentExecutionContextProvider.none();
    }
    
    @Around("@annotation(idempotent)")
    public Object around(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = signature.getMethod();
        
        // 构建策略
        IdempotentStrategy strategy = new IdempotentStrategy(
            idempotent.timeout(),
            idempotent.failOpen()
        );
        
        // 生成幂等性 Key
        RequestKeys keys = generateKey(joinPoint, method, idempotent);
        IdempotentKey key = keys.current();
        
        // 黑名单检查
        if (blacklistPolicy != null && (blacklistPolicy.isBlacklisted(key.getFullKey())
                || keys.historical().stream().anyMatch(old -> blacklistPolicy.isBlacklisted(old.getFullKey())))) {
            metricsService.recordValidationRejected("blacklist");
            throw new com.tiny.platform.infrastructure.idempotent.sdk.exception.IdempotentException("该幂等键已被加入黑名单");
        }
        
        // 构建上下文
        IdempotentContext context = new IdempotentContext(key, strategy);
        
        try {
            // 使用 Engine 执行
            Supplier<Object> execution = () -> {
                try {
                    return joinPoint.proceed();
                } catch (Throwable e) {
                    throw new RuntimeException(e);
                }
            };
            return keys.historical().isEmpty() ? engine.execute(context, execution)
                : engine.execute(context, keys.historical(), execution);
        } catch (com.tiny.platform.infrastructure.idempotent.core.exception.IdempotentException e) {
            // 转换为 SDK 异常
            throw new com.tiny.platform.infrastructure.idempotent.sdk.exception.IdempotentException(idempotent.message());
        } catch (RuntimeException e) {
            // 重新抛出业务异常
            if (e.getCause() instanceof Throwable) {
                throw e.getCause();
            }
            throw e;
        }
    }
    
    /**
     * 生成幂等性 key
     */
    private record RequestKeys(IdempotentKey current, List<IdempotentKey> historical) {}

    private RequestKeys generateKey(ProceedingJoinPoint joinPoint, Method method, Idempotent idempotent) {
        String keyExpression = idempotent.key();
        
        // 如果指定了 key 表达式，使用 SpEL 解析
        if (!keyExpression.isEmpty()) {
            String uniqueKey = parseKeyExpression(joinPoint, method, keyExpression);
            if (StringUtils.hasText(uniqueKey)) {
                return buildHttpKey(method, uniqueKey);
            }
            log.debug("幂等性key表达式结果为空，回退默认策略: method={}, expression={}",
                method.toGenericString(), keyExpression);
        }
        
        // 尝试使用 KeyResolver
        for (IdempotentKeyResolver resolver : keyResolvers) {
            try {
                IdempotentKey key = resolver.resolve(joinPoint, method, joinPoint.getArgs());
                if (key != null) {
                    return new RequestKeys(key, List.of());
                }
            } catch (Exception e) {
                log.debug("KeyResolver {} 解析失败: {}", resolver.getClass().getName(), e.getMessage());
            }
        }
        
        // 使用默认策略
        return generateDefaultKey(joinPoint, method);
    }

    private RequestKeys buildHttpKey(Method method, String uniqueKey) {
        String validatedKey = validateUniqueKey(uniqueKey);
        HttpServletRequest request = getRequest();
        String operation = request != null && StringUtils.hasText(request.getMethod()) && StringUtils.hasText(request.getRequestURI())
            ? request.getMethod() + " " + request.getRequestURI() : method.getDeclaringClass().getSimpleName() + "." + method.getName();
        String actor = executionContextProvider.actorId();
        Long tenant = executionContextProvider.activeTenantId();
        List<String> aliases = executionContextProvider.legacyActorIds();
        if (aliases.isEmpty()) {
            String scope = withTenantScope(operation, request, actor, tenant);
            return new RequestKeys(IdempotentKey.of("http", scope, validatedKey), List.of());
        }
        if (!StringUtils.hasText(actor)) throw new IdempotentException("缺少稳定的幂等账号标识");
        String prefix = tenant != null && tenant > 0 ? tenant + "|" : "";
        String accountScope = (prefix.isEmpty() ? "PLATFORM|" : prefix) + actor + "|";
        var historical = new LinkedHashSet<IdempotentKey>();
        for (String alias : aliases) {
            if (StringUtils.hasText(alias)) historical.add(IdempotentKey.of("http", prefix + alias + "|" + operation, validatedKey));
        }
        return new RequestKeys(accountKey(accountScope, operation, validatedKey), List.copyOf(historical));
    }

    private static IdempotentKey accountKey(String accountScope, String operation, String uniqueKey) {
        var key = IdempotentKey.of("http-account", accountScope + operation, uniqueKey);
        String full = key.getFullKey();
        if (full.codePointCount(0, full.length()) <= 512) return key;
        // The JDBC primary key is VARCHAR(512). Keep long operations distinct on every store.
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(operation.getBytes(StandardCharsets.UTF_8));
            return IdempotentKey.of("http-account", accountScope + "sha256=" + HexFormat.of().formatHex(digest), uniqueKey);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    private String withTenantScope(String baseScope, HttpServletRequest request, String currentUserId, Long activeTenantId) {
        String scope = baseScope;

        if (StringUtils.hasText(currentUserId)) {
            scope = currentUserId + "|" + scope;
        }

        if ((activeTenantId == null || activeTenantId <= 0) && request != null) {
            String activeTenantHeader = request.getHeader("X-Active-Tenant-Id");
            if (StringUtils.hasText(activeTenantHeader)) {
                try {
                    activeTenantId = Long.parseLong(activeTenantHeader);
                } catch (NumberFormatException e) {
                    log.debug("幂等性活动租户头格式非法，忽略: {}", activeTenantHeader);
                }
            }
        }
        if (activeTenantId != null && activeTenantId > 0) {
            return activeTenantId + "|" + scope;
        }
        return scope;
    }
    
    /**
     * 解析 SpEL 表达式生成 key
     */
    private String parseKeyExpression(ProceedingJoinPoint joinPoint, Method method, String expression) {
        try {
            EvaluationContext context = createEvaluationContext(joinPoint, method);
            Expression expr = parser.parseExpression(expression);
            Object value = expr.getValue(context);
            return value != null ? value.toString() : "";
        } catch (Exception e) {
            log.warn("解析幂等性key表达式失败: expression={}, error={}", expression, e.getMessage());
            return "";
        }
    }
    
    /**
     * 创建 SpEL 表达式上下文
     */
    private EvaluationContext createEvaluationContext(ProceedingJoinPoint joinPoint, Method method) {
        StandardEvaluationContext context = new StandardEvaluationContext();
        
        // 获取方法参数名
        String[] parameterNames = parameterNameDiscoverer.getParameterNames(method);
        Object[] args = joinPoint.getArgs();
        
        // 将参数添加到上下文
        if (parameterNames != null && args != null) {
            for (int i = 0; i < parameterNames.length && i < args.length; i++) {
                context.setVariable(parameterNames[i], args[i]);
            }
        }
        
        // 添加 HttpServletRequest 到上下文
        HttpServletRequest request = getRequest();
        if (request != null) {
            context.setVariable("request", request);
        }
        
        return context;
    }
    
    /**
     * 生成默认的幂等性 key
     */
    private RequestKeys generateDefaultKey(ProceedingJoinPoint joinPoint, Method method) {
        HttpServletRequest request = getRequest();
        String uniqueKey;
        
        // 优先使用请求头中的 X-Idempotency-Key
        if (request != null) {
            String idempotencyKey = request.getHeader(IDEMPOTENCY_KEY_HEADER);
            if (idempotencyKey != null && !idempotencyKey.isEmpty()) {
                uniqueKey = idempotencyKey;
            } else {
                // 否则使用方法名 + 参数值的 MD5
                String methodName = method.getDeclaringClass().getName() + "." + method.getName();
                String argsString = Arrays.stream(joinPoint.getArgs())
                        .map(arg -> arg != null ? arg.toString() : "null")
                        .collect(Collectors.joining(","));
                String key = methodName + ":" + argsString;
                uniqueKey = DigestUtils.md5DigestAsHex(key.getBytes(StandardCharsets.UTF_8));
            }
        } else {
            // 非 Web 环境
            String methodName = method.getDeclaringClass().getName() + "." + method.getName();
            String argsString = Arrays.stream(joinPoint.getArgs())
                    .map(arg -> arg != null ? arg.toString() : "null")
                    .collect(Collectors.joining(","));
            String key = methodName + ":" + argsString;
            uniqueKey = DigestUtils.md5DigestAsHex(key.getBytes(StandardCharsets.UTF_8));
        }
        
        return buildHttpKey(method, uniqueKey);
    }
    
    /**
     * 获取当前请求
     */
    private HttpServletRequest getRequest() {
        try {
            ServletRequestAttributes attributes = 
                    (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            return attributes != null ? attributes.getRequest() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String validateUniqueKey(String uniqueKey) {
        if (!StringUtils.hasText(uniqueKey)) {
            metricsService.recordValidationRejected("blank");
            throw new IdempotentException("幂等键不能为空");
        }
        if (!uniqueKey.equals(uniqueKey.trim())) {
            metricsService.recordValidationRejected("surrounding_whitespace");
            throw new IdempotentException("幂等键不能包含前后空白字符");
        }
        if (uniqueKey.length() < MIN_KEY_LENGTH || uniqueKey.length() > MAX_KEY_LENGTH) {
            metricsService.recordValidationRejected("length");
            throw new IdempotentException(
                String.format("幂等键长度必须在 %d 到 %d 个字符之间", MIN_KEY_LENGTH, MAX_KEY_LENGTH)
            );
        }
        if (!IDEMPOTENCY_KEY_PATTERN.matcher(uniqueKey).matches()) {
            metricsService.recordValidationRejected("format");
            throw new IdempotentException("幂等键只允许字母、数字、点、短横线、下划线和冒号");
        }
        return uniqueKey;
    }
}
