package dev.ytmlyrics.hook;

/** The optional metadata and queue seams can drift independently of the lyrics UI. */
record HostPlaybackProfile(String publisher, String metadataBuilderMethod, String contributorField,
                           String contributor, String metadataBuilder, String providerMethod,
                           String reader, String readerMethod, String endpoint, String queuePublisher,
                           String sessionField, String queueItemMetadata, boolean alternateQueueWindow) {
    static final HostPlaybackProfile V941 = new HostPlaybackProfile("acaf", "n", "n", "hey", "ek", "hP",
            "hlk", "H", "ajrz", "heo", "a", "hxg", false);
    static final HostPlaybackProfile V945 = new HostPlaybackProfile("acgv", "s", "v", "hee", "ej", "is",
            "hko", "I", "akda", "hdw", "c", "hwj", true);
}
