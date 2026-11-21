package com.listingservice.search;

/**
 * Single source of truth for Vietnamese accent folding inside SQL/JPQL {@code translate()}.
 * <p>
 * {@code translate(x, ACCENTED, PLAIN)} maps ACCENTED[i] to PLAIN[i]; the two strings MUST have the
 * same length and be aligned, otherwise every character after the first gap is mapped wrong
 * (review finding B6: "Đà Nẵng" used to become "aanang"). Upper-case letters are listed explicitly so
 * the result does not depend on the database's LC_CTYPE for {@code lower()}.
 * The Java-side equivalent is NFD + strip marks + đ→d (see {@code compactText}).
 */
public final class VietnameseTextFolding {

    public static final String ACCENTED =
            "áàảãạăắằẳẵặâấầẩẫậđéèẻẽẹêếềểễệíìỉĩịóòỏõọôốồổỗộơớờởỡợúùủũụưứừửữựýỳỷỹỵ"
            + "ÁÀẢÃẠĂẮẰẲẴẶÂẤẦẨẪẬĐÉÈẺẼẸÊẾỀỂỄỆÍÌỈĨỊÓÒỎÕỌÔỐỒỔỖỘƠỚỜỞỠỢÚÙỦŨỤƯỨỪỬỮỰÝỲỶỸỴ";

    public static final String PLAIN =
            "aaaaaaaaaaaaaaaaadeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyy"
            + "aaaaaaaaaaaaaaaaadeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyy";

    private VietnameseTextFolding() {
    }
}
