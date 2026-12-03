package com.tiny.platform.infrastructure.scheduling.service;
/** Application boundary consumed by HTTP; no caller-supplied tenant or actor. */
public interface ChainRunControlOperations {
    JdbcChainRunControlOperations.View read(long chain,long run);
    JdbcChainRunControlOperations.View command(long chain,long run,String verb,JdbcChainRunControlOperations.Input input);
    JdbcChainRunControlOperations.View readPlatform(long chain,long run);
    JdbcChainRunControlOperations.View commandPlatform(long chain,long run,String verb,JdbcChainRunControlOperations.Input input);
}
