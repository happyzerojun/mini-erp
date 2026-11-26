package kr.mini.erp.common;

/** 요청을 보낸 사용자. 감사 로그의 "누가"에 쓴다. 인증은 구현하지 않고 X-Actor 헤더를 그대로 믿는다. */
public final class ActorContext {
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private ActorContext() {}

    public static void set(String actor) { CURRENT.set(actor); }
    public static void clear() { CURRENT.remove(); }
    public static String current() {
        String a = CURRENT.get();
        return a == null ? "system" : a;
    }
}
