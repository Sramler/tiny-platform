package com.tiny.platform.numbering.api;

public interface NumberingFacade {

    /** Invocation audit values carried by commands; never a permission source or trusted actor proof. */
    record Invocation(
            String entryPoint, String actorId, String correlationId) {
        public static Invocation embedded() {
            return new Invocation("EMBEDDED", null, null);
        }

        public Invocation {
            entryPoint = entryPoint == null || entryPoint.isBlank() ? "EMBEDDED" : entryPoint;
            if (!entryPoint.matches("[A-Z_]{2,32}")) throw new IllegalArgumentException("invalid entryPoint");
            if (actorId != null && actorId.length() > 128) throw new IllegalArgumentException("actorId too long");
            if (correlationId != null && correlationId.length() > 128) throw new IllegalArgumentException("correlationId too long");
        }
    }


    GeneratedNumber generateAndBind(GenerateNumberCommand command);

    GeneratedNumber registerManualAndBind(RegisterManualNumberCommand command);

    GeneratedNumber reserve(ReserveNumberCommand command);

    GeneratedNumber bind(BindNumberCommand command);

    void release(ReleaseNumberCommand command);

    void voidNumber(VoidNumberCommand command);

    GeneratedNumber replace(ReplaceNumberCommand command);
}
