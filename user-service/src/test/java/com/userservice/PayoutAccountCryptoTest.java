package com.userservice;

import com.userservice.service.PayoutAccountCrypto;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class PayoutAccountCryptoTest {
    @Test
    void accountNumberIsEncryptedAndCanBeDecrypted() {
        PayoutAccountCrypto crypto = new PayoutAccountCrypto("test-key");
        String encrypted = crypto.encrypt("0123456789");
        assertThat(encrypted).doesNotContain("0123456789");
        assertThat(crypto.decrypt(encrypted)).isEqualTo("0123456789");
    }
}
