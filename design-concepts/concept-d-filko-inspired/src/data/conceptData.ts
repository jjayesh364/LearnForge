export type ScreenKey = 'login' | 'admin' | 'faculty' | 'student' | 'workspace';

export interface PlatformUser {
  id: string;
  name: string;
  email: string;
  role: 'FACULTY' | 'STUDENT' | 'ADMIN';
  status: 'ACTIVE' | 'INVITED' | 'LOCKED_INTEGRITY';
  cohortOrCourses: string;
  detail: string;
}

export interface FacultyAiQuestion {
  id: string;
  courseCode: string;
  chapterLabel: string;
  prompt: string;
  rationale: string;
  status: 'PENDING_REVIEW' | 'APPROVED' | 'REVISION_NEEDED';
}

export interface CourseModuleStep {
  number: number;
  title: string;
  subtitle: string;
  status: 'DONE' | 'ACTIVE' | 'LOCKED';
  quizStatus: string;
  codingStatus: string;
}

export const PLATFORM_USERS: PlatformUser[] = [
  {
    id: 'LF-1042',
    name: 'Dr. Kavita Iyer',
    email: 'k.iyer@university.edu',
    role: 'FACULTY',
    status: 'ACTIVE',
    cohortOrCourses: 'CS-301 · CS-202',
    detail: '2 AI questions pending review',
  },
  {
    id: 'LF-1089',
    name: 'Prof. Arvind Menon',
    email: 'a.menon@university.edu',
    role: 'FACULTY',
    status: 'ACTIVE',
    cohortOrCourses: 'CS-304 Databases',
    detail: 'All chapters verified',
  },
  {
    id: 'LF-2411',
    name: 'Ananya Sharma',
    email: 'a.sharma@student.university.edu',
    role: 'STUDENT',
    status: 'ACTIVE',
    cohortOrCourses: 'CS-301 · CS-304 · CS-202',
    detail: 'Ch. 3 AVL Coding Lab pending',
  },
  {
    id: 'LF-2418',
    name: 'Rohan Deshmukh',
    email: 'r.deshmukh@student.university.edu',
    role: 'STUDENT',
    status: 'INVITED',
    cohortOrCourses: 'CS-301 · CS-202',
    detail: 'Single-use token issued Dec 03',
  },
  {
    id: 'LF-2394',
    name: 'Meera Nair',
    email: 'm.nair@student.university.edu',
    role: 'STUDENT',
    status: 'LOCKED_INTEGRITY',
    cohortOrCourses: 'CS-301 Algorithms',
    detail: 'Integrity review scheduled',
  },
];

export const INITIAL_AI_QUESTIONS: FacultyAiQuestion[] = [
  {
    id: 'AI-301-04',
    courseCode: 'CS-301',
    chapterLabel: 'Chapter 3 · Balanced Search Trees',
    prompt:
      'After inserting keys [30, 10, 20] sequentially into an empty AVL tree, which rotation sequence restores height balance at the root?',
    rationale: 'Tests Left-Right (LR) double rotation vs single rotation.',
    status: 'PENDING_REVIEW',
  },
  {
    id: 'AI-304-02',
    courseCode: 'CS-304',
    chapterLabel: 'Chapter 4 · Concurrency Control',
    prompt:
      'Does Strict Two-Phase Locking guarantee both conflict serializability and prevention of cascading aborts?',
    rationale: 'Targets lock-release timing until commit point.',
    status: 'PENDING_REVIEW',
  },
  {
    id: 'AI-202-09',
    courseCode: 'CS-202',
    chapterLabel: 'Chapter 2 · Java Generics',
    prompt:
      'Why does List<? extends Number> prohibit invoking add(Integer.valueOf(5)) at compile time?',
    rationale: 'Approved for published quiz bank.',
    status: 'APPROVED',
  },
];

export const CS301_CHAPTERS: CourseModuleStep[] = [
  {
    number: 1,
    title: 'Asymptotic Analysis & Recurrences',
    subtitle: 'Master theorem bounds, tight complexity proofs, and recurrence trees.',
    status: 'DONE',
    quizStatus: 'Passed 92%',
    codingStatus: 'Passed 100/100',
  },
  {
    number: 2,
    title: 'Amortized Stacks & Ring Buffers',
    subtitle: 'Dynamic array doubling, potential-method accounting, and deque implementations.',
    status: 'DONE',
    quizStatus: 'Passed 85%',
    codingStatus: 'Passed 90/100',
  },
  {
    number: 3,
    title: 'Balanced AVL Trees & Rotations',
    subtitle: 'Height invariants, LL/RR/LR/RL re-linking, and Java 21 preorder verification.',
    status: 'ACTIVE',
    quizStatus: 'Passed 88%',
    codingStatus: 'Coding Lab Pending',
  },
  {
    number: 4,
    title: 'Binary Heaps & Priority Scheduling',
    subtitle: 'Locked until BOTH Chapter 3 Quiz and Java Coding Test pass.',
    status: 'LOCKED',
    quizStatus: 'Locked',
    codingStatus: 'Locked',
  },
  {
    number: 5,
    title: 'Shortest Paths & Directed Graphs',
    subtitle: 'Locked until Chapter 4 dual-gate clearance.',
    status: 'LOCKED',
    quizStatus: 'Locked',
    codingStatus: 'Locked',
  },
];

export const AVL_STARTER_JAVA = `import java.util.*;

public class Main {
    static class Node {
        int key, height = 1;
        Node left, right;
        Node(int key) { this.key = key; }
    }

    static int height(Node n) {
        return n == null ? 0 : n.height;
    }

    static Node rotateRight(Node y) {
        Node x = y.left;
        Node t2 = x.right;
        x.right = y;
        y.left = t2;
        y.height = Math.max(height(y.left), height(y.right)) + 1;
        x.height = Math.max(height(x.left), height(x.right)) + 1;
        return x;
    }

    static Node rotateLeft(Node x) {
        Node y = x.right;
        Node t2 = y.left;
        y.left = x;
        x.right = t2;
        x.height = Math.max(height(x.left), height(x.right)) + 1;
        y.height = Math.max(height(y.left), height(y.right)) + 1;
        return y;
    }

    static Node insert(Node node, int key) {
        if (node == null) return new Node(key);
        if (key < node.key) node.left = insert(node.left, key);
        else if (key > node.key) node.right = insert(node.right, key);
        else return node;

        node.height = 1 + Math.max(height(node.left), height(node.right));
        int bf = height(node.left) - height(node.right);
        if (bf > 1 && key < node.left.key) return rotateRight(node);
        if (bf < -1 && key > node.right.key) return rotateLeft(node);
        if (bf > 1 && key > node.left.key) {
            node.left = rotateLeft(node.left);
            return rotateRight(node);
        }
        if (bf < -1 && key < node.right.key) {
            node.right = rotateRight(node.right);
            return rotateLeft(node);
        }
        return node;
    }

    public static void main(String[] args) {
        Scanner sc = new Scanner(System.in);
        if (!sc.hasNextInt()) return;
        int n = sc.nextInt();
        Node root = null;
        for (int i = 0; i < n; i++) root = insert(root, sc.nextInt());
        StringJoiner out = new StringJoiner(" ");
        preorder(root, out);
        System.out.println(out);
    }

    static void preorder(Node node, StringJoiner out) {
        if (node == null) return;
        out.add(String.valueOf(node.key));
        preorder(node.left, out);
        preorder(node.right, out);
    }
}`;