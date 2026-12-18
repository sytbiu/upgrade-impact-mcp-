package io.github.sytbiu.upgradeimpact.bytecode;

import org.objectweb.asm.Opcodes;

/** JVM visibility levels, ordered from most to least visible. */
public enum Visibility {

	PUBLIC, PROTECTED, PACKAGE_PRIVATE, PRIVATE;

	public static Visibility of(int access) {
		if ((access & Opcodes.ACC_PUBLIC) != 0) {
			return PUBLIC;
		}
		if ((access & Opcodes.ACC_PROTECTED) != 0) {
			return PROTECTED;
		}
		if ((access & Opcodes.ACC_PRIVATE) != 0) {
			return PRIVATE;
		}
		return PACKAGE_PRIVATE;
	}

	/** Whether this level is strictly less visible than {@code other}. */
	public boolean narrowerThan(Visibility other) {
		return ordinal() > other.ordinal();
	}

	public String javaKeyword() {
		return switch (this) {
			case PUBLIC -> "public";
			case PROTECTED -> "protected";
			case PACKAGE_PRIVATE -> "package-private";
			case PRIVATE -> "private";
		};
	}

}
