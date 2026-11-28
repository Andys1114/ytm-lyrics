package dev.ytmlyrics.ui;

/** Only reveal the current timeline after the current WebView has a drawable frame. */
final class RendererHandoff {
    private long serial;
    private boolean sent, available;

    void timeline(long id) { serial=id; newPage(); }
    void newPage() { sent=false; available=false; }
    boolean sent() { return sent; }
    boolean available() { return available; }
    boolean markSent() {
        if(sent)return false;
        sent=true;
        return true;
    }
    boolean waitingFor(long id) { return sent && !available && id==serial; }
    boolean reveal(long id) {
        if(!waitingFor(id))return false;
        available=true;
        return true;
    }
}
