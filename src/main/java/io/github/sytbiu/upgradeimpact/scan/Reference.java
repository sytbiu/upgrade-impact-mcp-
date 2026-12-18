package io.github.sytbiu.upgradeimpact.scan;

/**
 * One place where the user's code refers to a class, method or field.
 *
 * @param kind what is referred to
 * @param owner internal name of the class named in the reference (for members: the class in the
 * constant pool, which may be a subclass of the one that declares the member)
 * @param name member name, or {@code null} for type references
 * @param descriptor member descriptor, or {@code null} for type references
 * @param staticAccess for members: whether the instruction is a static one (invokestatic,
 * getstatic, putstatic)
 * @param interfaceOwner for methods: whether the call is an interface method reference
 * @param write for fields: whether the field is assigned (putfield/putstatic)
 * @param location where in the user's code
 */
public record Reference(Kind kind, String owner, String name, String descriptor, boolean staticAccess,
		boolean interfaceOwner, boolean write, Location location) {

	public enum Kind {

		/** Any use of a type: new, cast, instanceof, catch, signature, annotation, class literal. */
		TYPE,
		/** A method or constructor call. */
		METHOD,
		/** A field read or write. */
		FIELD,
		/** The user's class extends the type. */
		EXTENDS,
		/** The user's class implements the interface. */
		IMPLEMENTS,
		/** The user's class declares a method that overrides one of the type's methods. */
		OVERRIDE

	}

	/**
	 * @param className internal name of the user's class
	 * @param member the user's method or field, or {@code null} for class-level uses
	 * @param line source line, or {@code -1} when unknown
	 */
	public record Location(String className, String member, int line) {

		@Override
		public String toString() {
			StringBuilder sb = new StringBuilder(className.replace('/', '.'));
			if (member != null) {
				sb.append('.').append(member);
			}
			if (line > 0) {
				sb.append(" (line ").append(line).append(')');
			}
			return sb.toString();
		}

	}

	public static Reference type(String owner, Location location) {
		return new Reference(Kind.TYPE, owner, null, null, false, false, false, location);
	}

}
