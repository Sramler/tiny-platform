package com.tiny.platform.core.oauth.security;
import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip;
import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort;
import java.io.IOException;import java.util.Objects;
import jakarta.servlet.*;import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
/** Installed after actual original-credential/scope admission. Binding alone performs no DB IO. */
public final class TrustedRiskRequestFilter extends OncePerRequestFilter {
 private final TrustedRiskFactsPort provider;
 public TrustedRiskRequestFilter(TrustedRiskFactsPort provider){this.provider=Objects.requireNonNull(provider);}
 protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws IOException,ServletException{
  try(var risk=TrustedRiskFactsPip.bind(provider);var evidence=com.tiny.platform.accesscontrol.application.pbac.OperationVerification.bind(key->{var session=request.getSession(false);if(session==null)return null;var values=session.getAttribute("tiny.operation-verification.v1");return values instanceof java.util.Map<?,?> map?map.get(key):null;})){chain.doFilter(request,response);}catch(IOException|ServletException|RuntimeException failure){throw failure;}catch(Exception failure){throw new ServletException(failure);}
 }
}
