package com.tiny.platform.infrastructure.export.pbac;
import com.tiny.platform.identityaccess.application.port.*;
import java.time.Instant;
import java.util.List;
/** Actual trusted adapter forwarding; counters observe store calls, no source/material/PDP mocks. */
final class CountingNativeDelegationAdapter implements DelegationAuthority.CurrentAuthority,DelegatedExecutionFacts {
 final DelegationAuthority.CurrentAuthority current;final DelegatedExecutionFacts reader;int validates,reads;
 CountingNativeDelegationAdapter(DelegationAuthority.CurrentAuthority current){this.current=current;if(!(current instanceof DelegatedExecutionFacts facts))throw new IllegalArgumentException();this.reader=facts;}
 public DelegationAuthority.Evidence capture(List<DelegationAuthority.Binding> b,String w){return current.capture(b,w);}
 public DelegationAuthority.Evidence captureSchedule(List<DelegationAuthority.Binding>b,Instant until,String w){return current.captureSchedule(b,until,w);}
 public void validateSubmission(List<DelegationAuthority.Binding>b,DelegationAuthority.Evidence e,String w){current.validateSubmission(b,e,w);}
 public void validateScheduleSubmission(List<DelegationAuthority.Binding>b,DelegationAuthority.Evidence e,String w){current.validateScheduleSubmission(b,e,w);}
 public void validateDerived(List<DelegationAuthority.Binding>p,List<DelegationAuthority.Binding>b,DelegationAuthority.Evidence e,String w){current.validateDerived(p,b,e,w);}
 public void validate(List<DelegationAuthority.Binding>b,DelegationAuthority.Evidence e,String w,DelegationAuthority.Stage s){validates++;current.validate(b,e,w,s);}
 public Facts validateAndRead(List<DelegationAuthority.Binding>b,DelegationAuthority.Evidence e,String w,DelegationAuthority.Stage s){reads++;return reader.validateAndRead(b,e,w,s);}
}
