package com.sparsh.fincore.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Decision 0034: the shard a user's deposits and withdrawals use, and the id their request hash uses. */
class SystemWalletsTest {

    private static final List<Long> SHARDS = List.of(100L, 101L, 102L, 103L);

    @Test
    void aUserAlwaysMapsToTheSameShard_walletIdModTheShardCount() {
        assertThat(SystemWallets.choose(SHARDS, 8).walletId()).isEqualTo(100L);   // 8 mod 4 = 0
        assertThat(SystemWallets.choose(SHARDS, 9).walletId()).isEqualTo(101L);
        assertThat(SystemWallets.choose(SHARDS, 14).walletId()).isEqualTo(102L);
        assertThat(SystemWallets.choose(SHARDS, 15).walletId()).isEqualTo(103L);
        assertThat(SystemWallets.choose(SHARDS, 15)).isEqualTo(SystemWallets.choose(SHARDS, 15));
    }

    @Test
    void consecutiveUsers_spreadOverEveryShard() {
        Set<Long> used = new HashSet<>();
        for (long wallet = 50; wallet < 54; wallet++) {
            used.add(SystemWallets.choose(SHARDS, wallet).walletId());
        }
        assertThat(used).containsExactlyInAnyOrderElementsOf(SHARDS);
    }

    @Test
    void theHashAlwaysUsesShardZero_whicheverShardIsBooked() {
        for (long wallet = 1; wallet <= 8; wallet++) {
            assertThat(SystemWallets.choose(SHARDS, wallet).hashWalletId()).isEqualTo(100L);
        }
    }

    @Test
    void oneShard_behavesLikeTheOldSingleSystemWallet() {
        SystemWallets.Choice choice = SystemWallets.choose(List.of(1L), 12345);
        assertThat(choice.walletId()).isEqualTo(1L);
        assertThat(choice.hashWalletId()).isEqualTo(1L);
    }

    @Test
    void noSystemWallet_isAnInternalError() {
        assertThatThrownBy(() -> SystemWallets.choose(List.of(), 1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("System wallet is missing");
    }
}
