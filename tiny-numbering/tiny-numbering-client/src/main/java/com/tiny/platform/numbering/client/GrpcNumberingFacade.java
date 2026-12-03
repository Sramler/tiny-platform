package com.tiny.platform.numbering.client;

import com.google.protobuf.Timestamp;
import com.tiny.platform.numbering.api.*;
import com.tiny.platform.numbering.grpc.v1.*;

public final class GrpcNumberingFacade implements NumberingFacade {
    private final NumberingServiceGrpc.NumberingServiceBlockingStub stub;

    public GrpcNumberingFacade(NumberingServiceGrpc.NumberingServiceBlockingStub stub) {
        this.stub = stub;
    }

    @Override
    public GeneratedNumber generateAndBind(GenerateNumberCommand command) {
        return map(stub.generateAndBind(GenerateAndBindRequest.newBuilder()
                .setRuleCode(command.ruleCode()).setRequestId(command.requestId())
                .setBusinessType(command.businessType()).setBusinessId(command.businessId())
                .putAllVariables(command.variables()).build()));
    }

    @Override
    public GeneratedNumber registerManualAndBind(RegisterManualNumberCommand command) {
        return map(stub.registerManualAndBind(RegisterManualAndBindRequest.newBuilder()
                .setRuleCode(command.ruleCode()).setRequestId(command.requestId())
                .setBusinessType(command.businessType()).setBusinessId(command.businessId())
                .setNumber(command.number()).setReason(command.reason()).build()));
    }

    @Override
    public GeneratedNumber reserve(ReserveNumberCommand command) {
        return map(stub.reserve(ReserveRequest.newBuilder()
                .setRuleCode(command.ruleCode()).setRequestId(command.requestId())
                .setBusinessType(command.businessType()).putAllVariables(command.variables())
                .setExpiresAt(Timestamp.newBuilder().setSeconds(command.expiresAt().getEpochSecond())
                        .setNanos(command.expiresAt().getNano()).build()).build()));
    }

    @Override
    public GeneratedNumber bind(BindNumberCommand command) {
        return map(stub.bind(BindRequest.newBuilder().setAllocationId(command.allocationId())
                .setBusinessType(command.businessType()).setBusinessId(command.businessId())
                .setRequestId(command.requestId()).build()));
    }

    @Override
    public void release(ReleaseNumberCommand command) {
        stub.release(ReleaseRequest.newBuilder().setAllocationId(command.allocationId())
                .setReason(command.reason()).setRequestId(command.requestId()).build());
    }

    @Override
    public void voidNumber(VoidNumberCommand command) {
        stub.voidNumber(VoidNumberRequest.newBuilder().setAllocationId(command.allocationId())
                .setReason(command.reason()).setRequestId(command.requestId()).build());
    }

    @Override
    public GeneratedNumber replace(ReplaceNumberCommand command) {
        return map(stub.replace(ReplaceRequest.newBuilder()
                .setOriginalAllocationId(command.originalAllocationId())
                .setRuleCode(command.ruleCode()).setRequestId(command.requestId())
                .setReason(command.reason()).putAllVariables(command.variables()).build()));
    }

    private static GeneratedNumber map(DocumentNumberResponse response) {
        return new GeneratedNumber(response.getAllocationId(), response.getValue(),
                response.getSequence(), response.getPeriodKey(), response.getPartitionKey(),
                response.getRuleVersion());
    }
}
