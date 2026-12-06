package com.llamalad7.mixinextras.sugar.impl.ref;

import com.llamalad7.mixinextras.service.MixinExtrasService;
import com.llamalad7.mixinextras.service.MixinExtrasVersion;
import com.llamalad7.mixinextras.sugar.impl.ref.generated.GeneratedImplDummy;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.llamalad7.mixinextras.utils.ASMUtils;
import com.llamalad7.mixinextras.utils.ClassGenUtils;
import org.apache.commons.lang3.StringUtils;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.InstructionAdapter;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.service.MixinService;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Set;
import java.util.Map;
import java.util.function.Consumer;

/**
 * We must generate implementations of {@link LocalRef} and co. at runtime so they implement all the required interfaces.
 * These objects will be shared between handlers that possibly use different relocations of MixinExtras.
 */
public class LocalRefClassGenerator {
    private static final String IMPL_PACKAGE = StringUtils.substringBeforeLast(LocalRefClassGenerator.class.getName(), ".").replace('.', '/') + "/generated";
    private static final Map<String, String> interfaceToImpl = new HashMap<>();

    public static String getForType(Type type) {
        Class<?> refInterface = LocalRefUtils.getInterfaceFor(type);
        int generation = MixinExtrasService.getInstance().getPackageGeneration();
        String key = generation + ";" + refInterface.getName();
        String owner = interfaceToImpl.get(key);
        if (owner != null) {
            return owner;
        }
        Set<String> interfaces = MixinExtrasService.getInstance().getAllClassNamesAtLeast(refInterface.getName(), MixinExtrasVersion.V0_2_0_BETA_5);
        Class<?> host = host(interfaces);
        String pkg = host == null ? IMPL_PACKAGE : StringUtils.substringBeforeLast(host.getName(), ".").replace('.', '/');
        owner = pkg + '/' + StringUtils.substringAfterLast(refInterface.getName(), ".") + "Impl"
                + (generation == 1 ? "" : "$" + generation);
        String desc = type.getDescriptor();
        String innerDesc = desc.length() == 1 ? desc : Type.getDescriptor(Object.class);
        interfaceToImpl.put(key, owner);
        ClassNode node = new ClassNode();
        node.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER | Opcodes.ACC_FINAL,
                owner,
                null,
                Type.getInternalName(Object.class),
                null
        );
        generateClass(node, owner, innerDesc, refInterface.getName(), interfaces);
        ClassGenUtils.defineClass(node, host == null ? GeneratedImplDummy.getLookup() : lookupIn(host));
        return owner;
    }

    private static Class<?> host(Set<String> interfaces) {
        Class<?> host = null;
        ClassLoader loader = GeneratedImplDummy.class.getClassLoader();
        for (String name : interfaces) {
            Class<?> itf;
            try {
                itf = MixinService.getService().getClassProvider().findClass(name, false);
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("Could not find " + name + "! Please report to it to Cleanroom!", e);
            }
            if (!visible(loader, itf)) {
                host = itf;
                loader = itf.getClassLoader();
            }
        }
        return host;
    }

    private static boolean visible(ClassLoader loader, Class<?> clazz) {
        try {
            return Class.forName(clazz.getName(), false, loader) == clazz;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private static MethodHandles.Lookup lookupIn(Class<?> host) {
        try {
            Method privateLookupIn = MethodHandles.class.getMethod("privateLookupIn", Class.class, MethodHandles.Lookup.class);
            return (MethodHandles.Lookup) privateLookupIn.invoke(null, host, MethodHandles.lookup());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Could not get a lookup in " + host + "! Please report to LlamaLad7!", e);
        }
    }

    private static void generateClass(ClassNode node, String owner, String innerDesc, String interfaceName, Set<String> interfaces) {
        Type objectType = ASMUtils.OBJECT_TYPE;
        Type innerType = Type.getType(innerDesc);

        for (String name : interfaces) {
            node.interfaces.add(name.replace('.', '/'));
        }
        node.visitField(Opcodes.ACC_PRIVATE, "value", innerDesc, null, null);
        node.visitField(Opcodes.ACC_PRIVATE, "state", "B", null, null);

        Consumer<InstructionAdapter> checkState = code -> {
            String runtime = Type.getInternalName(LocalRefRuntime.class);
            code.load(0, objectType);
            code.getfield(owner, "state", "B");
            Label passed = new Label();
            code.ifeq(passed);
            code.load(0, objectType);
            code.getfield(owner, "state", "B");
            code.invokestatic(runtime, "checkState", "(B)V", false);
            code.mark(passed);
        };

        genMethod(node, "<init>", "()V", code -> {
            code.load(0, objectType);
            code.invokespecial(objectType.getInternalName(), "<init>", "()V", false);
            code.load(0, objectType);
            code.iconst(LocalRefRuntime.UNINITIALIZED);
            code.putfield(owner, "state", "B");
            code.areturn(Type.VOID_TYPE);
        });

        genMethod(node, "get", "()" + innerDesc, code -> {
            checkState.accept(code);
            code.load(0, objectType);
            code.getfield(owner, "value", innerDesc);
            code.areturn(innerType);
        });

        genMethod(node, "set", "(" + innerDesc + ")V", code -> {
            checkState.accept(code);
            code.load(0, objectType);
            code.load(1, innerType);
            code.putfield(owner, "value", innerDesc);
            code.areturn(Type.VOID_TYPE);
        });

        genMethod(node, "init", "(" + innerDesc + ")V", code -> {
            code.load(0, objectType);
            code.load(1, innerType);
            code.putfield(owner, "value", innerDesc);
            code.load(0, objectType);
            code.iconst(0);
            code.putfield(owner, "state", "B");
            code.areturn(Type.VOID_TYPE);
        });

        genMethod(node, "dispose", "()" + innerDesc, code -> {
            checkState.accept(code);
            code.load(0, objectType);
            code.iconst(LocalRefRuntime.DISPOSED);
            code.putfield(owner, "state", "B");
            code.load(0, objectType);
            code.getfield(owner, "value", innerDesc);
            code.areturn(innerType);
        });

        genMethod(node, "toString", "()Ljava/lang/String;", code -> {
            String runtime = Type.getInternalName(LocalRefRuntime.class);
            code.aconst(interfaceName.substring(interfaceName.lastIndexOf('.') + 1));
            code.load(0, objectType);
            code.getfield(owner, "value", innerDesc);
            code.invokestatic("java/lang/String", "valueOf", "(" + getToStringArgument(innerDesc) + ")Ljava/lang/String;", false);
            code.load(0, objectType);
            code.getfield(owner, "state", "B");
            code.invokestatic(runtime, "localRefToString", "(Ljava/lang/String;Ljava/lang/String;B)Ljava/lang/String;", false);
            code.areturn(Type.getType(String.class));
        });
    }

    private static String getToStringArgument(String innerDesc) {
        if ("B".equals(innerDesc) || "S".equals(innerDesc)) {
            return "I";
        } else {
            return innerDesc;
        }
    }

    private static void genMethod(ClassVisitor cv, String name, String desc, Consumer<InstructionAdapter> code) {
        code.accept(new InstructionAdapter(cv.visitMethod(Opcodes.ACC_PUBLIC, name, desc, null, null)));
    }
}
