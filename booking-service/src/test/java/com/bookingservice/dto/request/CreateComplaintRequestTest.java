package com.bookingservice.dto.request;

import com.bookingservice.entity.ComplaintType;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class CreateComplaintRequestTest {

    @Test
    void rejectsInsecureAndOversizedEvidenceLists() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        CreateComplaintRequest request = new CreateComplaintRequest();
        request.setType(ComplaintType.SAFETY_ISSUE);
        request.setDescription("A valid complaint description");
        request.setEvidenceUrls(Collections.nCopies(11, "http://example.com/evidence.jpg"));

        assertThat(validator.validate(request)).hasSizeGreaterThanOrEqualTo(2);
    }
}
