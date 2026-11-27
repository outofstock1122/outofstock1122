package am.myfinance.core

import am.myfinance.core.text.MerchantNormalizer
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MerchantNormalizerTest {
    @Test fun `strips legal forms and punctuation`() {
        assertThat(MerchantNormalizer.normalize("SAS Supermarket LLC")).isEqualTo("sas supermarket")
        assertThat(MerchantNormalizer.normalize("ООО \"Ромашка\"")).isEqualTo("romashka")
        assertThat(MerchantNormalizer.normalize("«ՍԱՍ ՍՈՒՊԵՐՄԱՐԿԵՏ» ՍՊԸ")).isEqualTo("sas supermarket")
    }

    @Test fun `transliterated names match across scripts`() {
        assertThat(MerchantNormalizer.similarity("ՍԱՍ", "SAS")).isEqualTo(1.0)
        assertThat(MerchantNormalizer.similarity("САС", "SAS")).isEqualTo(1.0)
    }

    @Test fun `containment scores high but different names score low`() {
        assertThat(MerchantNormalizer.similarity("SAS", "SAS Supermarket")).isAtLeast(0.85)
        assertThat(MerchantNormalizer.similarity("SAS", "Yerevan City")).isLessThan(0.5)
        assertThat(MerchantNormalizer.similarity(null, "SAS")).isNull()
    }

    @Test fun `terminal ids are ignored`() {
        assertThat(MerchantNormalizer.normalize("SAS SUPERMARKET 00123456 YEREVAN AM")).isEqualTo("sas supermarket")
    }
}

class MerchantLocationTest {
    @Test fun `location is stripped only as suffix`() {
        assertThat(MerchantNormalizer.normalize("Yerevan City")).isEqualTo("yerevan city")
        assertThat(MerchantNormalizer.similarity("Yerevan City", "YEREVAN CITY SUPERMARKET YEREVAN AM")).isAtLeast(0.85)
    }
}
