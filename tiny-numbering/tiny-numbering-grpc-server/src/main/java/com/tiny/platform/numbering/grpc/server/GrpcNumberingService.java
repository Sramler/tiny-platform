package com.tiny.platform.numbering.grpc.server;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import com.google.protobuf.Empty;
import com.google.protobuf.Timestamp;
import com.tiny.platform.numbering.api.*;
import com.tiny.platform.numbering.grpc.v1.*;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Instant;

public class GrpcNumberingService extends NumberingServiceGrpc.NumberingServiceImplBase {
    private final AuthorizedNumberingFacade facade;
    private final AuthorizedNumberingBusinessFlowFacade businessFlow;
    private final AuthorizedRegulatoryNumberingFacade regulatory;

    public GrpcNumberingService(AuthorizedNumberingFacade facade, AuthorizedNumberingBusinessFlowFacade businessFlow,
            AuthorizedRegulatoryNumberingFacade regulatory) {
        this.facade = facade; this.businessFlow = businessFlow; this.regulatory = regulatory;
    }

    @Override
    public void generateAndBind(GenerateAndBindRequest request, StreamObserver<DocumentNumberResponse> observer) {
        unary(observer, () -> response(facade.generateAndBind(new GenerateNumberCommand(
                request.getRuleCode(), request.getRequestId(), request.getBusinessType(),
                request.getBusinessId(), request.getVariablesMap(), invocation()))));
    }

    @Override
    public void registerManualAndBind(
            RegisterManualAndBindRequest request,
            StreamObserver<DocumentNumberResponse> observer) {
        unary(observer, () -> response(facade.registerManualAndBind(
                new RegisterManualNumberCommand(
                        request.getRuleCode(), request.getRequestId(), request.getBusinessType(),
                        request.getBusinessId(), request.getNumber(), request.getReason(), invocation()))));
    }

    @Override
    public void reserve(ReserveRequest request, StreamObserver<DocumentNumberResponse> observer) {
        unary(observer, () -> response(facade.reserve(new ReserveNumberCommand(
                request.getRuleCode(), request.getRequestId(), request.getBusinessType(),
                request.getVariablesMap(), instant(request.getExpiresAt()), invocation()))));
    }

    private static Invocation invocation() {
        var authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        return new Invocation("GRPC",
                authentication == null ? null : authentication.getName(), null);
    }

    @Override
    public void bind(BindRequest request, StreamObserver<DocumentNumberResponse> observer) {
        unary(observer, () -> response(facade.bind(new BindNumberCommand(
                request.getAllocationId(), request.getBusinessType(), request.getBusinessId(),
                request.getRequestId()))));
    }

    @Override
    public void release(ReleaseRequest request, StreamObserver<Empty> observer) {
        unary(observer, () -> {
            facade.release(new ReleaseNumberCommand(
                    request.getAllocationId(), request.getReason(), request.getRequestId()));
            return Empty.getDefaultInstance();
        });
    }

    @Override
    public void voidNumber(VoidNumberRequest request, StreamObserver<Empty> observer) {
        unary(observer, () -> {
            facade.voidNumber(new VoidNumberCommand(
                    request.getAllocationId(), request.getReason(), request.getRequestId()));
            return Empty.getDefaultInstance();
        });
    }

    @Override
    public void replace(ReplaceRequest request, StreamObserver<DocumentNumberResponse> observer) {
        unary(observer, () -> response(facade.replace(new ReplaceNumberCommand(
                request.getOriginalAllocationId(), request.getRuleCode(), request.getRequestId(),
                request.getReason(), request.getVariablesMap()))));
    }

    @Override
    public void registerExternalNumber(RegisterExternalNumberRequest request,
            StreamObserver<ExternalNumberResponse> observer) {
        unary(observer, () -> external(businessFlow.registerExternalNumber(new RegisterExternalNumberCommand(
                request.getAggregateType(), request.getAggregateId(), request.getExternalSystem(),
                request.getExternalType(), request.getExternalNumber(), request.getMetadataMap(), request.getRequestId()))));
    }

    @Override
    public void linkBusinessNumber(LinkBusinessNumberRequest request,
            StreamObserver<BusinessNumberRelationResponse> observer) {
        unary(observer, () -> relation(businessFlow.link(new LinkBusinessNumberCommand(
                BusinessNumberRelationType.valueOf(request.getRelationType()), request.getSourceType(),
                request.getSourceId(), request.getTargetType(), request.getTargetId(),
                request.getMetadataMap(), request.getRequestId()))));
    }

    @Override
    public void listExternalNumbers(AggregateReferenceRequest request,
            StreamObserver<ExternalNumberListResponse> observer) {
        unary(observer, () -> ExternalNumberListResponse.newBuilder().addAllItems(
                businessFlow.externalNumbers(request.getAggregateType(), request.getAggregateId())
                        .stream().map(GrpcNumberingService::external).toList()).build());
    }

    @Override
    public void listBusinessRelations(AggregateReferenceRequest request,
            StreamObserver<BusinessNumberRelationListResponse> observer) {
        unary(observer, () -> BusinessNumberRelationListResponse.newBuilder().addAllItems(
                businessFlow.relations(request.getAggregateType(), request.getAggregateId())
                        .stream().map(GrpcNumberingService::relation).toList()).build());
    }

    private static ExternalNumberResponse external(ExternalNumberMapping item) {
        return ExternalNumberResponse.newBuilder().setId(item.id()).setAggregateType(item.aggregateType())
                .setAggregateId(item.aggregateId()).setExternalSystem(item.externalSystem())
                .setExternalType(item.externalType()).setExternalNumber(item.externalNumber())
                .setMetadataJson(item.metadataJson()).setRequestId(item.requestId())
                .setCreatedAt(timestamp(item.createdAt())).build();
    }

    private static BusinessNumberRelationResponse relation(BusinessNumberRelation item) {
        return BusinessNumberRelationResponse.newBuilder().setId(item.id())
                .setRelationType(item.relationType().name()).setSourceType(item.sourceType())
                .setSourceId(item.sourceId()).setTargetType(item.targetType()).setTargetId(item.targetId())
                .setMetadataJson(item.metadataJson()).setRequestId(item.requestId())
                .setCreatedAt(timestamp(item.createdAt())).build();
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }

    @Override public void postRegulatoryNumber(PostRegulatoryNumberRequest r,StreamObserver<RegulatoryLedgerEntryResponse> o){
        unary(o,()->regulatory(regulatory.post(new PostRegulatoryNumberCommand(r.getRuleCode(),r.getRequestId(),
                r.getLedgerBook(),r.getFiscalPeriod(),r.getBusinessType(),r.getBusinessId(),r.getVariablesMap(),invocation()))));}
    @Override public void requestRegulatoryAction(RequestRegulatoryActionRequest r,StreamObserver<RegulatoryGovernanceResponse> o){
        unary(o,()->governance(regulatory.requestAction(new RequestRegulatoryActionCommand(r.getLedgerEntryId(),
                RegulatoryActionType.valueOf(r.getActionType()),r.getReason(),r.getRequestId(),invocation()))));}
    @Override public void approveRegulatoryAction(ApproveRegulatoryActionRequest r,StreamObserver<RegulatoryGovernanceResponse> o){
        unary(o,()->governance(regulatory.approveAction(new ApproveRegulatoryActionCommand(r.getGovernanceRequestId(),
                r.getRequestId(),r.getReversalBusinessType(),r.getReversalBusinessId(),r.getVariablesMap(),invocation()))));}
    @Override public void rejectRegulatoryAction(RejectRegulatoryActionRequest r,StreamObserver<RegulatoryGovernanceResponse> o){
        unary(o,()->governance(regulatory.rejectAction(new RejectRegulatoryActionCommand(r.getGovernanceRequestId(),
                r.getReason(),r.getRequestId(),invocation()))));}
    @Override public void listRegulatoryEntries(ListRegulatoryEntriesRequest r,StreamObserver<RegulatoryLedgerEntryListResponse> o){
        unary(o,()->RegulatoryLedgerEntryListResponse.newBuilder().addAllItems(regulatory.entries(r.getLedgerBook(),
                r.getFiscalPeriod(),r.getLimit()==0?200:r.getLimit()).stream().map(GrpcNumberingService::regulatory).toList()).build());}
    private static RegulatoryLedgerEntryResponse regulatory(RegulatoryLedgerEntry e){var b=RegulatoryLedgerEntryResponse.newBuilder()
            .setId(e.id()).setAllocationId(e.allocationId()).setNumber(e.number()).setRuleCode(e.ruleCode())
            .setLedgerBook(e.ledgerBook()).setFiscalPeriod(e.fiscalPeriod()).setBusinessType(e.businessType())
            .setBusinessId(e.businessId()).setStatus(e.status()).setPostedBy(e.postedBy()).setPostedAt(timestamp(e.postedAt()));
        if(e.reversalOfId()!=null)b.setReversalOfId(e.reversalOfId()); return b.build();}
    private static RegulatoryGovernanceResponse governance(RegulatoryGovernanceRequest g){var b=RegulatoryGovernanceResponse.newBuilder()
            .setId(g.id()).setLedgerEntryId(g.ledgerEntryId()).setActionType(g.actionType().name()).setStatus(g.status())
            .setReason(g.reason()).setRequestedBy(g.requestedBy()).setRequestedAt(timestamp(g.requestedAt()));
        if(g.approvedBy()!=null)b.setApprovedBy(g.approvedBy()); if(g.decidedAt()!=null)b.setDecidedAt(timestamp(g.decidedAt()));
        if(g.resultLedgerEntryId()!=null)b.setResultLedgerEntryId(g.resultLedgerEntryId()); return b.build();}

    private static DocumentNumberResponse response(GeneratedNumber generated) {
        return DocumentNumberResponse.newBuilder()
                .setAllocationId(generated.allocationId()).setValue(generated.value())
                .setSequence(generated.sequence()).setPeriodKey(generated.periodKey())
                .setPartitionKey(generated.partitionKey()).setRuleVersion(generated.ruleVersion()).build();
    }

    private static Instant instant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    private static <T> void unary(StreamObserver<T> observer, Operation<T> operation) {
        try {
            var authentication=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            if(authentication==null || !authentication.isAuthenticated()
                || authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken) {
                observer.onError(Status.UNAUTHENTICATED.withDescription("Authenticated numbering caller required").asRuntimeException());
                return;
            }
            observer.onNext(operation.execute());
            observer.onCompleted();
        } catch (com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected exception) {
            observer.onError(Status.UNAUTHENTICATED.withDescription("Numbering token revoked").asRuntimeException());
        } catch (com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected exception) {
            observer.onError(Status.PERMISSION_DENIED.withDescription("Current numbering policy denies operation").asRuntimeException());
        } catch (org.springframework.security.access.AccessDeniedException exception) {
            observer.onError(Status.PERMISSION_DENIED.withDescription("Current numbering policy denies operation").asRuntimeException());
        } catch (org.springframework.security.core.AuthenticationException exception) {
            observer.onError(Status.UNAUTHENTICATED.withDescription("Numbering authentication rejected").asRuntimeException());
        } catch (IllegalArgumentException exception) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(exception.getMessage()).asRuntimeException());
        } catch (IllegalStateException exception) {
            observer.onError(Status.FAILED_PRECONDITION.withDescription(exception.getMessage()).asRuntimeException());
        }
    }

    @FunctionalInterface
    private interface Operation<T> { T execute(); }
}
