package io.github.sytbiu.upgradeimpact.bytecode;

import org.objectweb.asm.Opcodes;

/**
 * A field or method as declared in a class file.
 *
 * @param name       the member name, {@code <init>} for constructors
 * @param descriptor the JVM descriptor, e.g. {@code (Ljava/lang/String;)V}
 * @param access     the JVM access flags
 * @param deprecated whether the member is marked deprecated (flag or {@code @Deprecated})
 */
public record MemberModel(String name, String descriptor, int access, boolean deprecated) {

	/** The key that identifies a member inside its class: name and descriptor. */
	public String key() {
		return key(name, descriptor);
	}

	public static String key(String name, String descriptor) {
		return name + descriptor;
	}

	public boolean isStatic() {
		return (access & Opcodes.ACC_STATIC) != 0;
	}

	public boolean isAbstract() {
		return (access & Opcodes.ACC_ABSTRACT) != 0;
	}

	public boolean isFinal() {
		return (access & Opcodes.ACC_FINAL) != 0;
	}

	public boolean isPrivate() {
		return (access & Opcodes.ACC_PRIVATE) != 0;
	}

	public boolean isSynthetic() {
		return (access & Opcodes.ACC_SYNTHETIC) != 0;
	}

	public boolean isBridge() {
		return (access & Opcodes.ACC_BRIDGE) != 0;
	}

	public Visibility visibility() {
		return Visibility.of(access);
	}

}
