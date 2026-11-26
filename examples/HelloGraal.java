public class HelloGraal {
  public static void main(String[] args) {
    System.out.println("Hello from GraalVM Custom Runtime!");
    System.out.println(System.getProperty("java.vm.name"));
  }
}
