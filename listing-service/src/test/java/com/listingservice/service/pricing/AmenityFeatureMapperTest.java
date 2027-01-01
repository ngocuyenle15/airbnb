package com.listingservice.service.pricing;

import com.listingservice.constant.AmenityCategory;
import com.listingservice.entity.Amenity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AmenityFeatureMapperTest {

    private final AmenityFeatureMapper mapper = new AmenityFeatureMapper();

    @Test
    void mapsCanonicalCodesAndExcludesPoolTableFromPool() {
        List<Amenity> amenities = List.of(
                Amenity.builder().code("KITCHEN").name("Kitchen").category(AmenityCategory.BASIC).build(),
                Amenity.builder().code("TV").name("TV").category(AmenityCategory.BASIC).build(),
                Amenity.builder().code("PARKING_FREE").name("Free parking on premises").category(AmenityCategory.BASIC).build(),
                Amenity.builder().code("ELEVATOR").name("Elevator").category(AmenityCategory.FACILITIES).build(),
                Amenity.builder().code("BALCONY").name("Balcony").category(AmenityCategory.FACILITIES).build(),
                Amenity.builder().code("EXERCISE_EQUIPMENT").name("Exercise equipment").category(AmenityCategory.FACILITIES).build(),
                Amenity.builder().code("POOL_TABLE").name("Pool table").category(AmenityCategory.ENTERTAINMENT).build()
        );

        AmenityFeatureMapper.AmenityFlags flags = mapper.fromAmenities(amenities);

        assertThat(flags.hasKitchen()).isTrue();
        assertThat(flags.hasTv()).isTrue();
        assertThat(flags.hasParking()).isTrue();
        assertThat(flags.hasElevator()).isTrue();
        assertThat(flags.hasBalcony()).isTrue();
        assertThat(flags.hasGym()).isTrue();
        assertThat(flags.hasPool()).isFalse();
        assertThat(flags.hasWasher()).isFalse();
        assertThat(flags.hasWorkspace()).isFalse();
        assertThat(flags.hasBbq()).isFalse();
        assertThat(flags.coreCount()).isEqualTo(6);
    }

    @Test
    void fallsBackToVietnameseAndEnglishNames() {
        AmenityFeatureMapper.AmenityFlags flags = mapper.fromNames(List.of(
                "Ban công",
                "Thang máy",
                "Lò nướng BBQ",
                "Bể bơi",
                "Máy giặt",
                "Không gian riêng để làm việc"
        ));

        assertThat(flags.hasBalcony()).isTrue();
        assertThat(flags.hasElevator()).isTrue();
        assertThat(flags.hasBbq()).isTrue();
        assertThat(flags.hasPool()).isTrue();
        assertThat(flags.hasWasher()).isTrue();
        assertThat(flags.hasWorkspace()).isTrue();
        assertThat(flags.coreCount()).isEqualTo(6);
    }
}
