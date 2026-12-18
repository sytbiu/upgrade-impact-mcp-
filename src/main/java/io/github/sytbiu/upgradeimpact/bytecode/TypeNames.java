package io.github.sytbiu.upgradeimpact.bytecode;

import java.util.Arrays;
import java.util.stream.Collectors;

import org.objectweb.asm.Type;

/** Turns JVM internal names and descriptors into the Java spelling a developer recognises. */
public final class TypeNames {

	private TypeNames() {
	}

	/** {@code com/google/common/base/Objects$ToStringHelper} → {@code com.google.common.base.Objects.ToStringHelper}. */
	public static String javaName(String internalName) {
		return internalName.replace('/', '.').replace('$', '.');
	}

	/** {@code com.foo.Bar} or {@code com/foo/Bar} → {@code com/foo/Bar}. Nested classes need {@code $}. */
	public static String internalName(String className) {
		return className.trim().replace('.', '/');
	}

	/** Simple Java name of a type descriptor, e.g. {@code Ljava/lang/String;} → {@code java.lang.String}. */
	public static String typeName(String descriptor) {
		return Type.getType(descriptor).getClassName().replace('$', '.');
	}

	/** {@code (ILjava/lang/String;)V} → {@code (int, java.lang.String)}. */
	public static String parameterList(String methodDescriptor) {
		return Arrays.stream(Type.getArgumentTypes(methodDescriptor))
			.map(t -> t.getClassName().replace('$', '.'))
			.collect(Collectors.joining(", ", "(", ")"));
	}

	/** {@code Owner.method(int, java.lang.String)}; constructors are shown as {@code new Owner(...)}. */
	public static String methodSignature(String owner, String name, String descriptor) {
		String javaOwner = javaName(owner);
		if ("<init>".equals(name)) {
			return "new " + javaOwner + parameterList(descriptor);
		}
		if ("<clinit>".equals(name)) {
			return javaOwner + " static initializer";
		}
		return javaOwner + "." + name + parameterList(descriptor);
	}

	/** Like {@link #methodSignature} with the return type in front. */
	public static String methodSignatureWithReturn(String owner, String name, String descriptor) {
		if ("<init>".equals(name) || "<clinit>".equals(name)) {
			return methodSignature(owner, name, descriptor);
		}
		return Type.getReturnType(descriptor).getClassName().replace('$', '.') + " "
				+ methodSignature(owner, name, descriptor);
	}

	/** {@code Owner.field : type}. */
	public static String fieldSignature(String owner, String name, String descriptor) {
		return javaName(owner) + "." + name + " : " + typeName(descriptor);
	}

	/** Element internal name of an array type internal name like {@code [Lcom/foo/Bar;}, else the input. */
	public static String elementInternalName(String internalNameOrArray) {
		if (internalNameOrArray == null || !internalNameOrArray.startsWith("[")) {
			return internalNameOrArray;
		}
		Type element = Type.getType(internalNameOrArray).getElementType();
		return element.getSort() == Type.OBJECT ? element.getInternalName() : null;
	}

}
