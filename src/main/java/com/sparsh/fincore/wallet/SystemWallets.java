package com.sparsh.fincore.wallet;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Decision 0034: which system wallet shard a deposit or withdrawal uses.
 *
 * <p>The system wallet is the other side of every deposit and withdrawal. As one row, its lock made all of them run
 * one at a time, whoever the user. It is now several rows (shards), and a user always uses the same one:
 * {@code shards[userWalletId mod count]}. Users on different shards never wait for each other, and one user's own
 * movements already queue on their own wallet's lock, so a fixed shard per user costs no extra waiting.
 *
 * <p>The choice also returns the id of shard 0, the original system wallet. The idempotency request hash is computed
 * with that id, never with the shard actually used, so a retry still matches its stored request after shards are added
 * (which changes the mapping), and requests stored before sharding still match.
 */
@Component
public class SystemWallets {

    /** The shard wallet the movement locks and books against, and the stable id the request hash is computed with. */
    public record Choice(long walletId, long hashWalletId) {
    }

    private final WalletRepository wallets;
    private final String currency;

    public SystemWallets(WalletRepository wallets, @Value("${fincore.currency}") String currency) {
        this.wallets = wallets;
        this.currency = currency;
    }

    /** One indexed read of a few ids: the shard rows can be added by a migration, so they are not cached. */
    public Choice forUserWallet(long userWalletId) {
        return choose(wallets.findSystemWalletIds(currency), userWalletId);
    }

    static Choice choose(List<Long> shardIds, long userWalletId) {
        if (shardIds.isEmpty()) {
            throw new IllegalStateException("System wallet is missing");
        }
        long shardWallet = shardIds.get(Math.floorMod(userWalletId, shardIds.size()));
        return new Choice(shardWallet, shardIds.getFirst());
    }
}
