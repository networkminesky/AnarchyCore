package anarchy.minesky.core.impl.tags;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Ponte opcional com a API pública do AnarchyTags via reflexão cacheada.
 * O AnarchyTags é um plugin Bukkit com classloader isolado (e pode habilitar depois
 * do AnarchyCore), então as classes são carregadas pelo classloader do próprio plugin.
 */
public final class AnarchyTagsHook {

    private static final String PLUGIN_NAME = "AnarchyTags";
    private static final String API_CLASS = "anarchy.minesky.tags.api.AnarchyTagsAPI";
    private static final String PROVIDER_CLASS = "anarchy.minesky.tags.api.AnarchyTagsProvider";

    private final Logger logger;
    private volatile Binding binding;
    private volatile boolean warned;

    public AnarchyTagsHook(Plugin plugin) {
        this.logger = plugin.getLogger();
    }

    /**
     * Retorna true quando o viewer não pode ver a identidade real do target.
     */
    public boolean shouldHideIdentity(UUID viewerId, UUID targetId) {
        if (viewerId == null || targetId == null) {
            return false;
        }
        Binding b = binding();
        if (b == null) {
            return false;
        }
        try {
            Object result = b.shouldHideIdentity.invoke(b.api, viewerId, targetId);
            return result instanceof Boolean value && value;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Retorna o nome efetivo para o viewer. Quando a identidade está escondida,
     * a API devolve o componente ofuscado; o fallback nunca deve ser o nick real.
     */
    public Component effectiveDisplayName(UUID viewerId, UUID targetId, Component safeFallback) {
        if (targetId == null) {
            return safeFallback;
        }
        Binding b = binding();
        if (b == null || b.getEffectiveDisplayName == null) {
            return safeFallback;
        }
        try {
            Object result = b.getEffectiveDisplayName.invoke(b.api, viewerId, targetId, safeFallback);
            if (result instanceof Component component) {
                return component;
            }
        } catch (Throwable ignored) {
        }
        return safeFallback;
    }

    /**
     * Componente ofuscado ({@code §k<fakeName>}) obtido de {@code getHiddenNick}.
     */
    public Component obfuscatedName(UUID targetId) {
        if (targetId == null) {
            return null;
        }
        Binding b = binding();
        if (b == null || b.getHiddenNick == null) {
            return null;
        }
        try {
            Object result = b.getHiddenNick.invoke(b.api, targetId);
            if (!(result instanceof Optional<?> optional) || optional.isEmpty()) {
                return null;
            }
            Object info = optional.get();
            if (b.hiddenNickObfuscatedComponent != null) {
                Object component = b.hiddenNickObfuscatedComponent.invoke(info);
                if (component instanceof Component c) {
                    return c;
                }
            }
            if (b.hiddenNickFakeName != null) {
                Object fake = b.hiddenNickFakeName.invoke(info);
                if (fake instanceof String name && !name.isBlank()) {
                    return Component.text(name, NamedTextColor.GRAY, TextDecoration.OBFUSCATED);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Mascara nomes ocultos que apareçam no componente (mensagem de chat etc.).
     */
    public Component maskHiddenNames(Component component, UUID viewerId) {
        if (component == null) {
            return null;
        }
        Binding b = binding();
        if (b == null || b.maskHiddenNames == null) {
            return component;
        }
        try {
            Object result = b.maskHiddenNames.invoke(b.api, component, viewerId);
            if (result instanceof Component masked) {
                return masked;
            }
        } catch (Throwable ignored) {
        }
        return component;
    }

    public void onPluginEnable() {
        binding = null;
        warned = false;
        attachIfAvailable();
    }

    public void onPluginDisable() {
        binding = null;
    }

    public void detach() {
        binding = null;
    }

    private Binding binding() {
        Binding current = binding;
        if (current != null) {
            return current;
        }
        return attachIfAvailable();
    }

    private synchronized Binding attachIfAvailable() {
        Binding current = binding;
        if (current != null) {
            return current;
        }
        Plugin tags = Bukkit.getPluginManager().getPlugin(PLUGIN_NAME);
        if (tags == null || !tags.isEnabled()) {
            return null;
        }
        try {
            Binding created = bind(tags);
            binding = created;
            warned = false;
            return created;
        } catch (Throwable error) {
            if (!warned) {
                warned = true;
                logger.warning("[AnarchyCore] API do AnarchyTags indisponível para o chat: " + error.getMessage());
            }
            return null;
        }
    }

    private static Binding bind(Plugin tags) throws Exception {
        ClassLoader loader = tags.getClass().getClassLoader();
        Class<?> apiClass = loader.loadClass(API_CLASS);
        Class<?> providerClass = loader.loadClass(PROVIDER_CLASS);
        Object api = providerClass.getMethod("get").invoke(null);
        if (api == null || !apiClass.isInstance(api)) {
            throw new IllegalStateException("AnarchyTagsProvider.get() retornou API inválida");
        }

        Method shouldHideIdentity = findMethod(apiClass, "shouldHideIdentity", 2);
        Method getEffectiveDisplayName = findMethod(apiClass, "getEffectiveDisplayName", 3);
        Method getHiddenNick = findMethod(apiClass, "getHiddenNick", 1);
        Method maskHiddenNames = findMethod(apiClass, "maskHiddenNames", 2);

        if (shouldHideIdentity == null || getEffectiveDisplayName == null || maskHiddenNames == null) {
            throw new IllegalStateException("métodos de esconder identidade ausentes na AnarchyTagsAPI");
        }

        Method hiddenNickFakeName = null;
        Method hiddenNickObfuscatedComponent = null;
        if (getHiddenNick != null) {
            Class<?> hiddenInfoClass = genericOptionalType(getHiddenNick);
            if (hiddenInfoClass != null) {
                hiddenNickFakeName = findMethodByName(hiddenInfoClass, "fakeName", 0);
                hiddenNickObfuscatedComponent = findMethodByName(hiddenInfoClass, "obfuscatedComponent", 0);
            }
        }

        return new Binding(
                api,
                shouldHideIdentity,
                getEffectiveDisplayName,
                getHiddenNick,
                maskHiddenNames,
                hiddenNickFakeName,
                hiddenNickObfuscatedComponent);
    }

    private static Method findMethod(Class<?> type, String name, int parameterCount) {
        return findMethodByName(type, name, parameterCount);
    }

    private static Method findMethodByName(Class<?> type, String name, int parameterCount) {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameterCount) {
                return method;
            }
        }
        return null;
    }

    private static Class<?> genericOptionalType(Method method) {
        Type returnType = method.getGenericReturnType();
        if (returnType instanceof ParameterizedType parameterized) {
            Type[] arguments = parameterized.getActualTypeArguments();
            if (arguments.length == 1 && arguments[0] instanceof Class<?> type) {
                return type;
            }
        }
        return null;
    }

    private static final class Binding {
        private final Object api;
        private final Method shouldHideIdentity;
        private final Method getEffectiveDisplayName;
        private final Method getHiddenNick;
        private final Method maskHiddenNames;
        private final Method hiddenNickFakeName;
        private final Method hiddenNickObfuscatedComponent;

        private Binding(
                Object api,
                Method shouldHideIdentity,
                Method getEffectiveDisplayName,
                Method getHiddenNick,
                Method maskHiddenNames,
                Method hiddenNickFakeName,
                Method hiddenNickObfuscatedComponent) {
            this.api = api;
            this.shouldHideIdentity = shouldHideIdentity;
            this.getEffectiveDisplayName = getEffectiveDisplayName;
            this.getHiddenNick = getHiddenNick;
            this.maskHiddenNames = maskHiddenNames;
            this.hiddenNickFakeName = hiddenNickFakeName;
            this.hiddenNickObfuscatedComponent = hiddenNickObfuscatedComponent;
        }
    }
}
