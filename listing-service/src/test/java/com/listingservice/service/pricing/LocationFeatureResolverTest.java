package com.listingservice.service.pricing;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LocationFeatureResolverTest {

    private final LocationFeatureResolver resolver = new LocationFeatureResolver();

    @Test
    void resolvesDistrictFromVietnameseAddress() {
        assertThat(resolver.resolveSearchArea("123 Lê Lợi, Quận 1", "Hồ Chí Minh", null, 10.77, 106.70))
                .isEqualTo(LocationFeatureResolver.DISTRICT_1);
        assertThat(resolver.resolveSearchArea("45 Võ Văn Tần, Q.3", "Ho Chi Minh City", null, 10.78, 106.68))
                .isEqualTo(LocationFeatureResolver.DISTRICT_3);
        assertThat(resolver.resolveSearchArea("208 Nguyễn Hữu Cảnh, Bình Thạnh", "Hồ Chí Minh", null, 10.79, 106.72))
                .isEqualTo(LocationFeatureResolver.BINH_THANH);
        assertThat(resolver.resolveSearchArea("12 Phan Xích Long, Phú Nhuận", "Hồ Chí Minh", null, 10.80, 106.68))
                .isEqualTo(LocationFeatureResolver.PHU_NHUAN);
        assertThat(resolver.resolveSearchArea("Thảo Điền, TP Thủ Đức", "Hồ Chí Minh", null, 10.80, 106.73))
                .isEqualTo(LocationFeatureResolver.DISTRICT_2);
    }

    @Test
    void fallsBackToDefaultHcmcWhenOutsideDistrictAnchors() {
        assertThat(resolver.resolveSearchArea("100 Nguyễn Văn Linh, Quận 7", "Hồ Chí Minh", null, 10.73, 106.72))
                .isEqualTo(LocationFeatureResolver.DEFAULT_HCMC);
    }
}
