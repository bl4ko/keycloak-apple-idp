package at.klausbetz.provider;

import java.lang.reflect.Proxy;
import java.util.Map;

final class Stubs {

    private Stubs() {
    }

    static <T> T stub(Class<T> type, Map<String, Object> results) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> results.get(method.getName())));
    }
}
