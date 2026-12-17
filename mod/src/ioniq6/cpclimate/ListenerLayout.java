package ioniq6.cpclimate;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/** Validate the reply contract of every Binder transaction before allowing a reordered listener. */
final class ListenerLayout {
    int temperatures = -1, heating = -1, digitalKey = -1, modem = -1, last;

    static ListenerLayout resolve(String name, boolean body) {
        try {
            return inspect(Class.forName(name), Class.forName(name + "$Stub"), body);
        } catch (Exception | LinkageError unsupported) { return null; }
    }

    static ListenerLayout inspect(Class<?> iface, Class<?> stub, boolean body) throws Exception {
        ListenerLayout result = new ListenerLayout();
        Set<String> checked = new HashSet<>();
        for (String line : CarApi.lines(iface, stub)) {
            int code = Integer.parseInt(line.substring(0, line.indexOf(':')));
            String name = line.substring(line.indexOf(':') + 1, line.indexOf('('));
            if (code <= result.last || code > 0xffffff || !checked.add(name)) return null;
            result.last = code;
            Method method = CarApi.only(iface, name);
            if (method == null || method.getReturnType() != Void.TYPE) return null;
            String signature = CarApi.descriptor(method);
            if (!body && name.equals("onTemperatureInformation")) {
                if (!signature.equals("(FIFIFIFIFIFIFIFI)V")) return null;
                result.temperatures = code;
            } else if (body && name.equals("onRemoteTeleHeatingStatusChanged")) {
                if (!signature.equals("(II)V")) return null;
                result.heating = code;
            } else if (body && name.equals("onDigitalKeyDataChanged") && signature.equals("([B)V")) {
                result.digitalKey = code;
            } else if (body && name.equals("onModemInfoChanged") && signature.equals("([B)V")) {
                result.modem = code;
            } else if (!body && name.equals("onDatcStatus") && signature.equals("(Lcom/hkmc/datc/DatcStatus;)V")) {
                // Verified input-only parcelable. No result or out fields.
            } else {
                for (Class<?> parameter : method.getParameterTypes()) if (!parameter.isPrimitive()) return null;
            }
        }
        if (checked.size() != iface.getDeclaredMethods().length) return null;
        return (body ? result.heating : result.temperatures) > 0 ? result : null;
    }
}
