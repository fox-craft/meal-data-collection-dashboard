package com.amilenafrica.icca.sync;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PiiClassifierTest {

    @Test
    void namesContactsLocationsAndFreeTextArePersonal() {
        assertTrue(PiiClassifier.isPersonal("reporter_name", "text", "Your name"));
        assertTrue(PiiClassifier.isPersonal("hhPhone", "integer", null));
        assertTrue(PiiClassifier.isPersonal("national_id", "integer", null));
        assertTrue(PiiClassifier.isPersonal("q3", "select_one", "Name of the head of household"));
        assertTrue(PiiClassifier.isPersonal("gps", "geopoint", null));
        assertTrue(PiiClassifier.isPersonal("notes", "text", null));
        assertTrue(PiiClassifier.isPersonal("photo", "image", null));
        assertTrue(PiiClassifier.isPersonal("hh_id", "calculate", null));
    }

    @Test
    void codedAnswersAndCountsAreNot() {
        assertFalse(PiiClassifier.isPersonal("resp_sex", "select_one", "Sex of respondent"));
        assertFalse(PiiClassifier.isPersonal("hh_size", "integer", "Household size"));
        assertFalse(PiiClassifier.isPersonal("conservancy", "select_one", "Conservancy"));
        assertFalse(PiiClassifier.isPersonal("activity_type", "select_one", "Type of activity"));
    }
}
