package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.dto.response.CompositeListingResponse;
import com.listingservice.dto.response.CompositeListingResponse.AvailabilityData;
import com.listingservice.dto.response.CompositeListingResponse.BookingRequestData;
import com.listingservice.dto.response.CompositeListingResponse.NightlyPriceData;
import com.listingservice.dto.response.CompositeListingResponse.PriceQuoteData;
import com.listingservice.dto.response.CompositeListingResponse.RatingData;
import com.listingservice.entity.CustomPricing;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.entity.ListingPricing;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.repository.CustomPricingRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.AvailabilityClient;
import com.listingservice.service.HostProfileClient;
import com.listingservice.service.IListingDetailService;
import com.listingservice.service.RatingClient;
import com.listingservice.service.pricing.StayPriceCalculator;
import com.listingservice.service.pricing.StayPriceCalculator.StayPriceQuote;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class ListingDetailService implements IListingDetailService {

  private final ListingRepository listingRepository;
  private final HostProfileClient hostProfileClient;
  private final AvailabilityClient availabilityClient;
  private final RatingClient ratingClient;
  private final CustomPricingRepository customPricingRepository;
  private final com.listingservice.repository.AvailabilityCalendarRepository availabilityCalendarRepository;

  @Override
  @Transactional(readOnly = true)
  public PriceQuoteData getPriceQuote(UUID listingId, LocalDate checkIn, LocalDate checkOut) {
    Listing listing = listingRepository.findById(listingId)
        .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));
    if (listing.getStatus() != ListingStatus.ACTIVE) {
      throw new AppException(ErrorCode.LISTING_UNAVAILABLE);
    }
    if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)
        || StayPriceCalculator.exceedsMaxStay(checkIn, checkOut)) {
      throw new AppException(ErrorCode.INVALID_DATE_RANGE);
    }
    if (checkIn.isBefore(LocalDate.now(com.listingservice.scheduling.ListingSuspensionExpiryJob.BUSINESS_ZONE))) {
      throw new AppException(ErrorCode.PAST_DATE_NOT_ALLOWED);
    }
    List<CustomPricing> customPrices = customPricingRepository
        .findByListingListingIdAndDateBetween(listingId, checkIn, checkOut.minusDays(1));
    return toPriceQuoteData(StayPriceCalculator.quote(listing.getPricing(), customPrices, checkIn, checkOut));
  }

  private static PriceQuoteData toPriceQuoteData(StayPriceQuote quote) {
    PriceQuoteData data = new PriceQuoteData();
    data.setBasePrice(quote.nightlySubtotal());
    data.setDiscount(quote.discount());
    data.setDiscountType(quote.discountType() == null ? null : quote.discountType().name());
    data.setCleaningFee(quote.cleaningFee());
    data.setServiceFee(quote.serviceFee());
    data.setTotalPrice(quote.total());
    data.setNightlyPrices(quote.nightlyPrices().stream().map(night -> {
      NightlyPriceData nightly = new NightlyPriceData();
      nightly.setDate(night.date());
      nightly.setPrice(night.price());
      return nightly;
    }).toList());
    return data;
  }

  @Override
  public CompositeListingResponse getDetail(
      UUID listingId,
      LocalDate checkIn,
      LocalDate checkOut,
      Integer adults,
      Integer children,
      Integer infants,
      Integer pets) {
    Listing listing = listingRepository.findById(listingId)
        .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));

    if (listing.getStatus() != ListingStatus.ACTIVE) {
      throw new AppException(ErrorCode.LISTING_UNAVAILABLE);
    }

    validateStayRequest(listing, checkIn, checkOut, adults, children, infants, pets);

    int nights = (int) ChronoUnit.DAYS.between(checkIn, checkOut);
    boolean hostBlocked = availabilityCalendarRepository != null
        && availabilityCalendarRepository.hasBlockedDateInRange(listingId, checkIn, checkOut.minusDays(1));
    boolean violatesStayNightsRule = false;
    if (!hostBlocked && availabilityCalendarRepository != null) {
      List<com.listingservice.entity.AvailabilityCalendar> calendarRows = availabilityCalendarRepository
          .findByListingListingIdAndDateBetween(listingId, checkIn, checkOut.minusDays(1));
      if (calendarRows != null) {
        violatesStayNightsRule = calendarRows.stream().anyMatch(row ->
            (row.getMinNights() != null && nights < row.getMinNights())
                || (row.getMaxNights() != null && nights > row.getMaxNights()));
      }
    }
    boolean available = !hostBlocked && !violatesStayNightsRule && availabilityClient.isAvailable(listingId, checkIn, checkOut);

    ListingPricing pricing = listing.getPricing();
    BigDecimal nightlyPrice = pricing != null && pricing.getBasePrice() != null
        ? pricing.getBasePrice()
        : BigDecimal.ZERO;
    // B5: one pricing function for the whole stay (custom date price > weekend price > base price,
    // weekly/monthly discount, cleaning + service fee) instead of basePrice x nights.
    List<CustomPricing> customPrices = customPricingRepository
        .findByListingListingIdAndDateBetween(listingId, checkIn, checkOut.minusDays(1));
    StayPriceQuote quote = StayPriceCalculator.quote(pricing, customPrices, checkIn, checkOut);

    CompositeListingResponse res = new CompositeListingResponse();
    res.setListingId(listing.getListingId());
    res.setTitle(listing.getTitle());
    res.setDescription(listing.getDescription());
    res.setPricePerNight(nightlyPrice);
    res.setLocation(publicLocation(listing));
    res.setPhotos(toPhotoUrls(listing));
    res.setCreatedAt(listing.getCreatedAt() == null ? null : listing.getCreatedAt().toInstant(ZoneOffset.UTC));
    res.setHost(hostProfileClient.getHostProfile(listing.getHostId()));

    AvailabilityData availabilityData = new AvailabilityData();
    availabilityData.setAvailable(available);
    availabilityData.setNights(nights);
    res.setAvailability(availabilityData);

    // Same function as /price-quote, which booking-service uses to charge: quote == charged amount.
    res.setPricing(toPriceQuoteData(quote));

    RatingData ratingData = new RatingData();
    ratingData.setAverage(ratingClient.getAverageRating(listingId));
    res.setRating(ratingData);

    BookingRequestData requestData = new BookingRequestData();
    requestData.setCheckIn(checkIn);
    requestData.setCheckOut(checkOut);
    requestData.setAdults(adults);
    requestData.setChildren(children);
    requestData.setInfants(infants);
    requestData.setPets(pets);
    requestData.setGuests(safeInt(adults) + safeInt(children));
    res.setRequest(requestData);

    return res;
  }

  private void validateStayRequest(
      Listing listing,
      LocalDate checkIn,
      LocalDate checkOut,
      Integer adults,
      Integer children,
      Integer infants,
      Integer pets) {
    if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)
        || StayPriceCalculator.exceedsMaxStay(checkIn, checkOut)
        || checkIn.isBefore(LocalDate.now(com.listingservice.scheduling.ListingSuspensionExpiryJob.BUSINESS_ZONE))) {
      throw new AppException(ErrorCode.INVALID_DATE_RANGE);
    }
    if (safeInt(adults) < 1 || safeInt(children) < 0 || safeInt(infants) < 0 || safeInt(pets) < 0) {
      throw new AppException(ErrorCode.MAX_GUESTS_INVALID);
    }

    int countedGuests = safeInt(adults) + safeInt(children);
    if (listing.getMaxGuests() == null || countedGuests > listing.getMaxGuests()) {
      throw new AppException(ErrorCode.GUEST_COUNT_EXCEEDS_CAPACITY);
    }

    if (safeInt(pets) > 0
        && (listing.getHouseRules() == null || !Boolean.TRUE.equals(listing.getHouseRules().getPetsAllowed()))) {
      throw new AppException(ErrorCode.PETS_NOT_ALLOWED);
    }
    if (safeInt(children) > 0
        && listing.getHouseRules() != null
        && !Boolean.TRUE.equals(listing.getHouseRules().getChildrenAllowed())) {
      throw new AppException(ErrorCode.CHILDREN_NOT_ALLOWED);
    }
  }

  private List<String> toPhotoUrls(Listing listing) {
    if (listing.getPhotos() == null) {
      return List.of();
    }
    return listing.getPhotos().stream()
        .map(ListingPhoto::getPhotoUrl)
        .filter(Objects::nonNull)
        .toList();
  }

  private int safeInt(Integer value) {
    return value == null ? 0 : value;
  }

  private String publicLocation(Listing listing) {
    return Stream.of(listing.getCity(), listing.getState(), listing.getCountry())
        .filter(Objects::nonNull)
        .map(String::trim)
        .filter(value -> !value.isEmpty())
        .collect(Collectors.joining(", "));
  }
}
