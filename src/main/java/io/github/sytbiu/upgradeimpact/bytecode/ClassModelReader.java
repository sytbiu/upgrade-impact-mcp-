package io.github.sytbiu.upgradeimpact.bytecode;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Reads the linking-relevant parts of a class file into a {@link ClassModel}. */
public final class ClassModelReader {

	static final String DEPRECATED_ANNOTATION = "Ljava/lang/Deprecated;";

	private static final int VISIBILITY_FLAGS = Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE;

	private ClassModelReader() {
	}

	public static ClassModel read(byte[] classFile) {
		Collector collector = new Collector();
		new ClassReader(classFile).accept(collector,
				ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
		return collector.toModel();
	}

	private static final class Collector extends ClassVisitor {

		private String name;

		private int access;

		private String superName;

		private List<String> interfaces = List.of();

		private boolean deprecated;

		private final Map<String, MemberModel> methods = new LinkedHashMap<>();

		private final Map<String, MemberModel> fields = new LinkedHashMap<>();

		Collector() {
			super(Opcodes.ASM9);
		}

		@Override
		public void visit(int version, int access, String name, String signature, String superName,
				String[] interfaces) {
			this.name = name;
			this.access = access;
			this.superName = superName;
			this.interfaces = interfaces == null ? List.of() : Arrays.asList(interfaces);
			this.deprecated = (access & Opcodes.ACC_DEPRECATED) != 0;
		}

		@Override
		public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
			if (DEPRECATED_ANNOTATION.equals(descriptor)) {
				deprecated = true;
			}
			return null;
		}

		@Override
		public void visitInnerClass(String innerName, String outerName, String simpleName, int innerAccess) {
			// The class file of a nested class always says public or package-private; the real
			// visibility (private, protected) and the static flag live in the InnerClasses entry.
			if (innerName.equals(name)) {
				access = (access & ~VISIBILITY_FLAGS) | (innerAccess & VISIBILITY_FLAGS)
						| (innerAccess & Opcodes.ACC_STATIC);
			}
		}

		@Override
		public FieldVisitor visitField(int fieldAccess, String fieldName, String descriptor, String signature,
				Object value) {
			MemberHolder holder = new MemberHolder(fieldName, descriptor, fieldAccess);
			return new FieldVisitor(Opcodes.ASM9) {
				@Override
				public AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
					holder.markIfDeprecated(annotation);
					return null;
				}

				@Override
				public void visitEnd() {
					MemberModel member = holder.toModel();
					fields.put(member.key(), member);
				}
			};
		}

		@Override
		public MethodVisitor visitMethod(int methodAccess, String methodName, String descriptor, String signature,
				String[] exceptions) {
			MemberHolder holder = new MemberHolder(methodName, descriptor, methodAccess);
			return new MethodVisitor(Opcodes.ASM9) {
				@Override
				public AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
					holder.markIfDeprecated(annotation);
					return null;
				}

				@Override
				public void visitEnd() {
					MemberModel member = holder.toModel();
					methods.put(member.key(), member);
				}
			};
		}

		ClassModel toModel() {
			return new ClassModel(name, access, superName, interfaces, methods, fields, deprecated);
		}

	}

	private static final class MemberHolder {

		private final String name;

		private final String descriptor;

		private final int access;

		private boolean deprecated;

		MemberHolder(String name, String descriptor, int access) {
			this.name = name;
			this.descriptor = descriptor;
			this.access = access;
			this.deprecated = (access & Opcodes.ACC_DEPRECATED) != 0;
		}

		void markIfDeprecated(String annotation) {
			if (DEPRECATED_ANNOTATION.equals(annotation)) {
				deprecated = true;
			}
		}

		MemberModel toModel() {
			return new MemberModel(name, descriptor, access & ~Opcodes.ACC_DEPRECATED, deprecated);
		}

	}

}
