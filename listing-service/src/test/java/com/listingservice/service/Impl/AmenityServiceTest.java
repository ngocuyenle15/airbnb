package com.listingservice.service.Impl;

import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.mapper.IAmenityMapper;
import com.listingservice.repository.AmenityRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(MockitoExtension.class)
class AmenityServiceTest {

    @Mock
    private AmenityRepository amenityRepository;

    @Mock
    private IAmenityMapper amenityMapper;

    @InjectMocks
    private AmenityService amenityService;

    @Test
    void getAmenitiesByCategory_rejectsUnknownCategory() {
        assertThatThrownBy(() -> amenityService.getAmenitiesByCategory("not-a-category"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        org.assertj.core.api.Assertions.assertThat(exception.getErrorCode())
                                .isEqualTo(ErrorCode.INVALID_AMENITY_CATEGORY));
    }
}
