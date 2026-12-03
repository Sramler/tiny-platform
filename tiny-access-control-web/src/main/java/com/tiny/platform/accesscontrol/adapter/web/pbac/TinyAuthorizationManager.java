package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.*;
import java.util.function.*;
import java.util.regex.Pattern;
import org.springframework.security.authorization.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/** One HTTP authorization entry: resolve the deployed operation and validate its current identity/scope.
 * A granted HTTP decision only permits entering the controller: it is not an object permission.
 * Business transactions call the common PbacExecutionService (Spring adapter: TinyObjectAuthorizationManager)
 * after loading and fencing the target. Object conditions, explicit denies, source versions and commit
 * deadlines remain final checks; route registration never grants a permission. */
public final class TinyAuthorizationManager implements AuthorizationManager<RequestAuthorizationContext> {
    private static final AuthorizationManager<RequestAuthorizationContext> AUTHENTICATED = AuthenticatedAuthorizationManager.authenticated();
    public enum Scope {
        PLATFORM, TENANT, PLATFORM_OR_TENANT
    }

    public record Resolved(Invocation invocation, Scope scope, AuthenticationCheck authenticationCheck,List<Invocation> commandInvocations) {
        public Resolved(Invocation invocation,Scope scope,AuthenticationCheck authenticationCheck) {
            this(invocation,scope,authenticationCheck,List.of());
        }
        public Resolved {
            Objects.requireNonNull(scope); Objects.requireNonNull(authenticationCheck);commandInvocations=List.copyOf(commandInvocations);
            if((invocation==null)==commandInvocations.isEmpty())throw new IllegalArgumentException("One direct operation or explicit command branches required");
        }
    }
    public static final class AmbiguousBindingException extends IllegalStateException {
        public AmbiguousBindingException() { super("Ambiguous HTTP resource declaration"); }
    }
    public enum AuthenticationCheck { SCOPE_ONLY, FINAL_PEP, HTTP_AND_FINAL_PEP }
    public enum VariableType {
        POSITIVE_LONG("[1-9][0-9]{0,18}"), POSITIVE_INT("[1-9][0-9]{0,9}"),
        UUID("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"),
        SEGMENT("[^/]+"), EXPORT_ID("[A-Za-z0-9][A-Za-z0-9._-]{0,63}"),
        WORKFLOW_ID("[^/]{1,64}"), BUSINESS_TYPE("[^/;]{1,64}"), BUSINESS_ID("[^/;]{1,128}");
        private final String pattern;
        VariableType(String pattern) { this.pattern = pattern; }
        boolean accepts(String value) {
            if (value == null || (this == SEGMENT && value.isBlank()) || !value.matches(pattern)) return false;
            if (this == WORKFLOW_ID && !value.equals(value.strip())) return false;
            try {
                if (this == POSITIVE_LONG) return Long.parseLong(value) > 0;
                if (this == POSITIVE_INT) return Integer.parseInt(value) > 0;
                return true;
            } catch (NumberFormatException invalid) { return false; }
        }
    }
    /** A deployed command branch. The business controller still selects and authorizes the actual command. */
    public record ExecutionCommand(String commandKey, String tenantExecutionPoint, String platformExecutionPoint) {
        public ExecutionCommand {
            if (commandKey == null || !commandKey.matches("[A-Za-z][A-Za-z0-9_-]{0,99}")
                    || tenantExecutionPoint == null || tenantExecutionPoint.isBlank()
                    || platformExecutionPoint == null || platformExecutionPoint.isBlank())
                throw new IllegalArgumentException("Complete API command execution mapping required");
        }
    }
    public record Route(String bindingId, String method, String template, Map<String, VariableType> variables,
                        String tenantExecutionPoint, String platformExecutionPoint, String resourceExpression,
                        Scope scope, AuthenticationCheck authenticationCheck, List<ExecutionCommand> executionCommands) {
        public Route(String bindingId, String method, String template, Map<String, VariableType> variables,
                String tenantExecutionPoint, String platformExecutionPoint, String resourceExpression,
                Scope scope, AuthenticationCheck authenticationCheck) {
            this(bindingId, method, template, variables, tenantExecutionPoint, platformExecutionPoint,
                    resourceExpression, scope, authenticationCheck, List.of());
        }
        public Route {
            Objects.requireNonNull(bindingId); Objects.requireNonNull(method); Objects.requireNonNull(template);
            Objects.requireNonNull(tenantExecutionPoint); Objects.requireNonNull(platformExecutionPoint);
            Objects.requireNonNull(resourceExpression); Objects.requireNonNull(scope); Objects.requireNonNull(authenticationCheck);
            variables = Map.copyOf(variables);
            executionCommands = List.copyOf(executionCommands);
            if (executionCommands.size() > 100 || executionCommands.stream().map(ExecutionCommand::commandKey).distinct().count() != executionCommands.size()
                    || scope != Scope.PLATFORM && executionCommands.stream().map(ExecutionCommand::tenantExecutionPoint).distinct().count() != executionCommands.size()
                    || scope != Scope.TENANT && executionCommands.stream().map(ExecutionCommand::platformExecutionPoint).distinct().count() != executionCommands.size())
                throw new IllegalArgumentException("Distinct bounded API command branches required");
            if (bindingId.isBlank() || !Set.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(method)
                    || !template.startsWith("/") || tenantExecutionPoint.isBlank() || platformExecutionPoint.isBlank()
                    || resourceExpression.isBlank()) throw new IllegalArgumentException("Complete HTTP operation binding required");
            Set<String> pathVariables = placeholders(template);
            if (!pathVariables.equals(variables.keySet()) || !pathVariables.containsAll(placeholders(resourceExpression)))
                throw new IllegalArgumentException("Resource variables must be declared by the route");
        }
    }
    private static final Pattern VARIABLE = Pattern.compile("\\{([A-Za-z][A-Za-z0-9]*)}");
    private record Compiled(Route route, Pattern path, List<String> names) {}
    /** Complete snapshot validation shared by storage and compilation; does not compile patterns. */
    public static void validate(List<Route> routes) {
        if (routes.isEmpty()) throw new IllegalArgumentException("API resource binding snapshot is empty");
        Set<String> paths = new HashSet<>();
        Map<String, AuthenticationCheck> authenticationChecks = new HashMap<>();
        for (var route : routes) {
            if (!paths.add(route.method() + " " + route.template()))
                throw new IllegalArgumentException("Duplicate resource route");
            var previous = authenticationChecks.putIfAbsent(route.bindingId(), route.authenticationCheck());
            if (previous != null && previous != route.authenticationCheck())
                throw new IllegalArgumentException("One credential contract required per API binding family");
            var matcher = VARIABLE.matcher(route.template());
            Set<String> names = new HashSet<>();
            while (matcher.find()) if (!names.add(matcher.group(1)))
                throw new IllegalArgumentException("Repeated path variable");
        }
    }
    /** Verify deployed references against the same immutable registry used by final business PEPs.
     * Non-applicable scope columns are storage placeholders, not executable branches. */
    public static void validate(List<Route> routes, OperationRegistry operations) {
        Objects.requireNonNull(operations);
        validate(routes);
        for (var route : routes) {
            if (route.executionCommands().isEmpty() && route.scope() != Scope.PLATFORM)
                requireExecutionPoint(route, Scope.TENANT, route.tenantExecutionPoint(), operations);
            if (route.executionCommands().isEmpty() && route.scope() != Scope.TENANT)
                requireExecutionPoint(route, Scope.PLATFORM, route.platformExecutionPoint(), operations);
            for (var command : route.executionCommands()) {
                if (route.scope() != Scope.PLATFORM)
                    requireExecutionPoint(route, Scope.TENANT, command.tenantExecutionPoint(), operations);
                if (route.scope() != Scope.TENANT)
                    requireExecutionPoint(route, Scope.PLATFORM, command.platformExecutionPoint(), operations);
            }
        }
    }
    private static void requireExecutionPoint(Route route, Scope scope, String point, OperationRegistry operations) {
        try {
            operations.requireExecutionPoint(point);
        } catch (IllegalArgumentException missing) {
            throw new IllegalArgumentException("Unregistered HTTP execution point: binding=" + route.bindingId()
                    + ", route=" + route.method() + " " + route.template() + ", scope=" + scope
                    + ", executionPoint=" + point, missing);
        }
    }
    public static String path(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            path = request.getRequestURI();
            String context = request.getContextPath();
            if (path != null && context != null && !context.isEmpty() && path.startsWith(context + "/"))
                path = path.substring(context.length());
        }
        return path == null ? "" : path;
    }

    private static Set<String> placeholders(String expression) {
        Set<String> names = new LinkedHashSet<>(); var matcher = VARIABLE.matcher(expression);
        while (matcher.find()) names.add(matcher.group(1));
        if (VARIABLE.matcher(expression).replaceAll("").matches(".*[{}].*")) throw new IllegalArgumentException("Invalid resource expression");
        return names;
    }
    /** Immutable compiled route family for inspection and operation resolution, without another manager. */
    public static final class Binding implements Function<HttpServletRequest, Optional<Invocation>> {
        private final List<Route> declarations;
        public String id() { return declarations.getFirst().bindingId(); }
        private final List<Compiled> compiled;
        public Binding(List<Route> declarations) {
            this.declarations = List.copyOf(declarations);
            validate(declarations);
            this.compiled = declarations.stream().map(route -> {
                var matcher = VARIABLE.matcher(route.template());
                StringBuilder regex = new StringBuilder("^"); List<String> names = new ArrayList<>(); int end = 0;
                while (matcher.find()) {
                    regex.append(Pattern.quote(route.template().substring(end, matcher.start())));
                    String name = matcher.group(1);
                    names.add(name); regex.append('(').append(route.variables().get(name).pattern).append(')'); end = matcher.end();
                }
                regex.append(Pattern.quote(route.template().substring(end))).append('$');
                return new Compiled(route, Pattern.compile(regex.toString()), List.copyOf(names));
            }).toList();
        }
        @Override public Optional<Invocation> apply(HttpServletRequest request) { return resolve(request); }

        public List<Route> routes() { return declarations; }
        /** Multi-command HTTP routes do not imply one business action before the controller parses the command. */
        public Optional<Invocation> resolve(HttpServletRequest request) { return resolveBinding(request).map(Resolved::invocation); }
        public Optional<Resolved> resolveBinding(HttpServletRequest request) {
            Resolved result = null;
            for (var candidate : compiled) {
                if (!candidate.route().method().equals(request.getMethod())) continue;
                var match = candidate.path().matcher(path(request));
                if (!match.matches()) continue;
                Map<String, String> values = new HashMap<>(); boolean valid = true;
                for (int i = 0; i < candidate.names().size(); i++) {
                    String name = candidate.names().get(i), value = match.group(i + 1);
                    if (!candidate.route().variables().get(name).accepts(value)) { valid = false; break; }
                    values.put(name, value);
                }
                if (!valid) continue;
                String target = VARIABLE.matcher(candidate.route().resourceExpression())
                        .replaceAll(variable -> java.util.regex.Matcher.quoteReplacement(values.get(variable.group(1))));
                if (result != null) throw new AmbiguousBindingException();
                boolean platform="PLATFORM".equals(TenantContext.getActiveScopeType());
                var commands=candidate.route().executionCommands();
                if(commands.isEmpty()) {
                    String point=platform?candidate.route().platformExecutionPoint():candidate.route().tenantExecutionPoint();
                    result = new Resolved(new Invocation(point, target), candidate.route().scope(), candidate.route().authenticationCheck());
                } else result = new Resolved(null,candidate.route().scope(),candidate.route().authenticationCheck(),
                    commands.stream().map(command->new Invocation(platform?command.platformExecutionPoint():command.tenantExecutionPoint(),target)).toList());
            }
            return Optional.ofNullable(result);
        }
    }
    public static TinyAuthorizationManager fromRoutes(List<Route> routes, java.time.Clock clock) {
        Objects.requireNonNull(clock);
        if (routes.isEmpty()) throw new IllegalStateException("Deployed API resource registry must not be empty");
        // Validate the entire snapshot, including collisions spanning different families.
        validate(routes);
        Map<String, List<Route>> families = new LinkedHashMap<>();
        for (Route route : routes) families.computeIfAbsent(route.bindingId(), key -> new ArrayList<>()).add(route);
        return new TinyAuthorizationManager(families.values().stream().map(Binding::new).toList(), clock);
    }

    private record CompiledBindings(List<Route> routes, List<Binding> bindings) {}

    /** Refreshes from the sole persistent source; an unavailable/invalid source never reuses stale data. */
    public static TinyAuthorizationManager persistent(Supplier<List<Route>> source, java.time.Clock clock) {
        Objects.requireNonNull(source); Objects.requireNonNull(clock);
        return new TinyAuthorizationManager(new Supplier<>() {
            private volatile CompiledBindings previous;
            public List<Binding> get() {
                var current = List.copyOf(source.get());
                var loaded = previous;
                if (loaded != null && current.equals(loaded.routes())) return loaded.bindings();
                var compiled = fromRoutes(current, clock).bindings();
                previous = new CompiledBindings(current, compiled);
                return compiled;
            }
        }, clock);
    }
    public Binding binding(String id) {
        return bindings().stream().filter(binding -> binding.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown HTTP binding: " + id));
    }
    private final Supplier<List<Binding>> source;
    private final Clock clock;
    private TinyAuthorizationManager(List<Binding> bindings, Clock clock) {
        this.clock = Objects.requireNonNull(clock);
        var snapshot=List.copyOf(bindings);
        if(snapshot.stream().map(Binding::id).distinct().count()!=snapshot.size())throw new IllegalArgumentException("Duplicate HTTP binding ID");
        this.source=()->snapshot;
    }
    private TinyAuthorizationManager(Supplier<List<Binding>> source, Clock clock) { this.source=source; this.clock=Objects.requireNonNull(clock); }
    public List<Binding> bindings(){return source.get();}
    /** Pins one complete source read for multi-step resource-management inspection. */
    public TinyAuthorizationManager snapshot(){return new TinyAuthorizationManager(bindings(), clock);}
    public List<Route> routes() {
        return bindings().stream().flatMap(binding -> binding.routes().stream()).toList();
    }
    /** Registration facts only; this is never an authorization decision. */
    public List<String> registeredBindingIds(HttpServletRequest request) {
        return bindings().stream().filter(binding -> binding.resolveBinding(request).isPresent()).map(Binding::id).toList();
    }
    public Optional<Invocation> resolve(HttpServletRequest request) {
        var matches=find(request);if(matches.size()>1)throw new IllegalStateException("Ambiguous PBAC HTTP execution binding");
        return matches.isEmpty()?Optional.empty():Optional.ofNullable(matches.getFirst().invocation());
    }
    public AuthorizationResult authorize(Supplier<? extends Authentication> authentication,RequestAuthorizationContext context) {
        List<Resolved> matches;
        try { matches=find(context.getRequest()); }
        catch (AmbiguousBindingException ambiguous) { return new AuthorizationDecision(false); }
        // Ambiguity must never fall through to another manager or legacy authorization.
        if(matches.size()!=1)return new AuthorizationDecision(false);
        var match = matches.getFirst();
        return authorizeResolved(authentication, context, match);
    }
    private List<Resolved> find(HttpServletRequest request) {
        var result=new ArrayList<Resolved>();
        for (var binding : bindings()) binding.resolveBinding(request).ifPresent(result::add);
        return List.copyOf(result);
    }
    private AuthorizationDecision authorizeResolved(Supplier<? extends Authentication> authentication, RequestAuthorizationContext context, Resolved binding) {
        var actor = authentication.get();
        var authenticated = AUTHENTICATED.authorize(() -> actor, context);
        if (authenticated == null || !authenticated.isGranted() || !matchesCurrentScope(binding.scope()))
            return new AuthorizationDecision(false);
        if (binding.authenticationCheck() == AuthenticationCheck.SCOPE_ONLY) return new AuthorizationDecision(true);
        var original = VerifiedCredentialContext.current();
        if (original == null || original.kind() != VerifiedCredentialContext.Kind.REQUEST) return new AuthorizationDecision(false);
        var subject = CurrentSubjectIdentity.resolveUserId(actor);
        if (subject == null || !Objects.equals(subject, original.subjectId())
                || !Objects.equals(TenantContext.getActiveScopeType(), original.scopeType())
                || !Objects.equals(TenantContext.getActiveTenantId(), original.tenantId())
                || !Objects.equals(TenantContext.getActiveScopeId(), original.scopeId())) return new AuthorizationDecision(false);
        if (binding.authenticationCheck() == AuthenticationCheck.HTTP_AND_FINAL_PEP) {
            var now = clock.instant();
            if (!now.isBefore(original.authenticationUntil()) || !now.isBefore(original.authorityUntil()))
                return new AuthorizationDecision(false);
        }
        return new AuthorizationDecision(true);
    }
    private static boolean matchesCurrentScope(Scope expected) {
            Long tenant = TenantContext.getActiveTenantId();
            Long scopeId = TenantContext.getActiveScopeId();
            String type = TenantContext.getActiveScopeType();
            boolean platform = "PLATFORM".equals(type) && tenant == null && scopeId == null;
            boolean tenantScope = "TENANT".equals(type) && tenant != null && tenant > 0 && tenant.equals(scopeId);
            return switch (expected) {
                case PLATFORM -> platform;
                case TENANT -> tenantScope;
                case PLATFORM_OR_TENANT -> platform || tenantScope;
            };
        }
}
