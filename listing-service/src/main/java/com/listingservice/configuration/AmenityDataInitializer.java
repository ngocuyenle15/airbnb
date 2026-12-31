package com.listingservice.configuration;

import com.listingservice.constant.AmenityCategory;
import com.listingservice.entity.Amenity;
import com.listingservice.repository.AmenityRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class AmenityDataInitializer implements CommandLineRunner {

    AmenityRepository amenityRepository;

    private record SeedAmenity(String code, String name, AmenityCategory category) {}

    private static final List<SeedAmenity> DEFAULT_AMENITIES = List.of(
            new SeedAmenity("WIFI", "Wi-Fi", AmenityCategory.BASIC),
            new SeedAmenity("TV", "TV", AmenityCategory.BASIC),
            new SeedAmenity("KITCHEN", "Kitchen", AmenityCategory.BASIC),
            new SeedAmenity("WASHER", "Washer", AmenityCategory.BASIC),
            new SeedAmenity("PARKING_FREE", "Free parking on premises", AmenityCategory.BASIC),
            new SeedAmenity("PARKING_PAID", "Paid parking on premises", AmenityCategory.BASIC),
            new SeedAmenity("AIR_CONDITIONING", "Air conditioning", AmenityCategory.BASIC),
            new SeedAmenity("WORKSPACE", "Dedicated workspace", AmenityCategory.BASIC),

            new SeedAmenity("POOL", "Pool", AmenityCategory.FACILITIES),
            new SeedAmenity("HOT_TUB", "Hot tub", AmenityCategory.FACILITIES),
            new SeedAmenity("PATIO", "Patio", AmenityCategory.FACILITIES),
            new SeedAmenity("BALCONY", "Balcony", AmenityCategory.FACILITIES),
            new SeedAmenity("ELEVATOR", "Elevator", AmenityCategory.FACILITIES),
            new SeedAmenity("GYM", "Gym", AmenityCategory.FACILITIES),
            new SeedAmenity("BBQ_GRILL", "BBQ grill", AmenityCategory.FACILITIES),
            new SeedAmenity("OUTDOOR_DINING", "Outdoor dining area", AmenityCategory.FACILITIES),
            new SeedAmenity("FIRE_PIT", "Fire pit", AmenityCategory.FACILITIES),
            new SeedAmenity("EXERCISE_EQUIPMENT", "Exercise equipment", AmenityCategory.FACILITIES),
            new SeedAmenity("OUTDOOR_SHOWER", "Outdoor shower", AmenityCategory.FACILITIES),

            new SeedAmenity("POOL_TABLE", "Pool table", AmenityCategory.ENTERTAINMENT),
            new SeedAmenity("INDOOR_FIREPLACE", "Indoor fireplace", AmenityCategory.ENTERTAINMENT),
            new SeedAmenity("PIANO", "Piano", AmenityCategory.ENTERTAINMENT),
            new SeedAmenity("LAKE_ACCESS", "Lake access", AmenityCategory.ENTERTAINMENT),
            new SeedAmenity("BEACH_ACCESS", "Beach access", AmenityCategory.ENTERTAINMENT),
            new SeedAmenity("SKI_IN_OUT", "Ski-in/ski-out", AmenityCategory.ENTERTAINMENT),

            new SeedAmenity("SMOKE_ALARM", "Smoke alarm", AmenityCategory.SAFETY),
            new SeedAmenity("FIRST_AID_KIT", "First aid kit", AmenityCategory.SAFETY),
            new SeedAmenity("FIRE_EXTINGUISHER", "Fire extinguisher", AmenityCategory.SAFETY),
            new SeedAmenity("CO_ALARM", "Carbon monoxide alarm", AmenityCategory.SAFETY)
    );

    @Override
    @Transactional
    public void run(String... args) {
        for (SeedAmenity seed : DEFAULT_AMENITIES) {
            Optional<Amenity> byCode = amenityRepository.findByCodeIgnoreCase(seed.code());
            if (byCode.isPresent()) {
                continue;
            }

            Optional<Amenity> byName = amenityRepository.findByNameIgnoreCase(seed.name());
            if (byName.isPresent()) {
                Amenity existing = byName.get();
                if (existing.getCode() == null || existing.getCode().isBlank()) {
                    existing.setCode(seed.code());
                    amenityRepository.save(existing);
                }
                continue;
            }

            amenityRepository.save(Amenity.builder()
                    .code(seed.code())
                    .name(seed.name())
                    .category(seed.category())
                    .build());
        }
    }
}
