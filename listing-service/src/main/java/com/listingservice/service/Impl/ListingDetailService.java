package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.dto.response.CompositeListingResponse;
import com.listingservice.dto.response.CompositeListingResponse.AvailabilityData;
import com.listingservice.dto.response.CompositeListingResponse.BookingRequestData;
import com.listingservice.dto.response.CompositeListingResponse.PriceQuoteData;
import com.listingservice.dto.response.CompositeListingResponse.RatingData;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.entity.ListingPricing;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.AvailabilityClient;
import com.listingservice.service.HostProfileClient;
import com.listingservice.service.IListingDetailService;
import com.listingservice.service.RatingClient;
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
    boolean available = availabilityClient.isAvailable(listingId, checkIn, checkOut);

    ListingPricing pricing = listing.getPricing();
    BigDecimal nightlyPrice = pricing != null && pricing.getBasePrice() != null
        ? pricing.getBasePrice()
        : BigDecimal.ZERO;
    BigDecimal cleaningFee = pricing != null && pricing.getCleaningFee() != null
        ? pricing.getCleaningFee()
        : BigDecimal.ZERO;
    BigDecimal serviceRate = pricing != null && pricing.getServiceFeePercentage() != null
        ? pricing.getServiceFeePercentage().divide(BigDecimal.valueOf(100))
        : BigDecimal.ZERO;

    BigDecimal basePrice = nightlyPrice.multiply(BigDecimal.valueOf(nights));
    BigDecimal serviceFee = basePrice.multiply(serviceRate);
    BigDecimal totalPrice = basePrice.add(cleaningFee).add(serviceFee);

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

    PriceQuoteData priceQuoteData = new PriceQuoteData();
    priceQuoteData.setBasePrice(basePrice);
    priceQuoteData.setCleaningFee(cleaningFee);
    priceQuoteData.setServiceFee(serviceFee);
    priceQuoteData.setTotalPrice(totalPrice);
    res.setPricing(priceQuoteData);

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
    if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn) || checkIn.isBefore(LocalDate.now())) {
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
