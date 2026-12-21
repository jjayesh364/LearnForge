export type ScreenKey = 'login' | 'admin' | 'faculty' | 'student' | 'workspace';

export interface DirectoryUser {
  id: string;
  name: string;
  email: string;
  department: string;
  role: 'FACULTY' | 'STUDENT' | 'ADMIN';
  status: 'ACTIVE' | 'INVITED' | 'LOCKED_INTEGRITY';
  enrolledOrAssigned: string;
  lastActive: string;
}

export interface CourseRecord {
  code: string;
  title: string;
  instructor: string;
  chapters: number;
  enrolled: number;
  passRate: number;
  status: 'Published' | 'In Review';
}

export interface AiDraftQuestion {
  id: string;
  courseCode: string;
  chapterTitle: string;
  type: 'MCQ' | 'CODING_RUBRIC';
  prompt: string;
  modelSource: string;
  status: 'PENDING_REVIEW' | 'APPROVED' | 'REVISION_REQUESTED';
  createdAt: string;
}

export interface ChapterUnit {
  numeral: string;
  number: number;
  title: string;
  readingTime: string;
  quizScore: string | null;
  quizPassed: boolean;
  codingScore: string | null;
  codingPassed: boolean;
  state: 'COMPLETED' | 'CURRENT' | 'LOCKED';
}

export const DIRECTORY_USERS: DirectoryUser[] = [
  {
    id: 'USR-1042',
    name: 'Dr. Kavita Iyer',
    email: 'k.iyer@university.edu',
    department: 'Computer Science',
    role: 'FACULTY',
    status: 'ACTIVE',
    enrolledOrAssigned: 'CS-301 · CS-202',
    lastActive: '14 mins ago',
  },
  {
    id: 'USR-1089',
    name: 'Prof. Arvind Menon',
    email: 'a.menon@university.edu',
    department: 'Data Engineering',
    role: 'FACULTY',
    status: 'ACTIVE',
    enrolledOrAssigned: 'CS-304',
    lastActive: '1 hr ago',
  },
  {
    id: 'USR-2411',
    name: 'Ananya Sharma',
    email: 'a.sharma@student.university.edu',
    department: 'B.Tech CSE · Sem V',
    role: 'STUDENT',
    status: 'ACTIVE',
    enrolledOrAssigned: '3 Active Courses',
    lastActive: 'Online now',
  },
  {
    id: 'USR-2418',
    name: 'Rohan Deshmukh',
    email: 'r.deshmukh@student.university.edu',
    department: 'B.Tech CSE · Sem V',
    role: 'STUDENT',
    status: 'INVITED',
    enrolledOrAssigned: 'Pending Activation',
    lastActive: 'Invite sent Dec 02',
  },
  {
    id: 'USR-2394',
    name: 'Meera Nair',
    email: 'm.nair@student.university.edu',
    department: 'B.Tech CSE · Sem V',
    role: 'STUDENT',
    status: 'LOCKED_INTEGRITY',
    enrolledOrAssigned: 'Session Revoked',
    lastActive: 'Locked Dec 01',
  },
];

export const COURSE_CATALOG: CourseRecord[] = [
  {
    code: 'CS-301',
    title: 'Data Structures and Algorithms',
    instructor: 'Dr. Kavita Iyer',
    chapters: 6,
    enrolled: 142,
    passRate: 84,
    status: 'Published',
  },
  {
    code: 'CS-304',
    title: 'Database Management Systems',
    instructor: 'Prof. Arvind Menon',
    chapters: 5,
    enrolled: 128,
    passRate: 79,
    status: 'Published',
  },
  {
    code: 'CS-202',
    title: 'Object-Oriented Programming',
    instructor: 'Dr. Kavita Iyer',
    chapters: 6,
    enrolled: 165,
    passRate: 91,
    status: 'Published',
  },
];

export const INITIAL_AI_QUESTIONS: AiDraftQuestion[] = [
  {
    id: 'AIQ-311',
    courseCode: 'CS-301',
    chapterTitle: 'Ch. III · Balanced Search Trees',
    type: 'MCQ',
    prompt:
      'In an AVL tree of height h, what is the minimum number of nodes N(h) required to maintain the balance factor invariant across all subtrees?',
    modelSource: 'AI Draft · Syllabus Anchor §3.2',
    status: 'PENDING_REVIEW',
    createdAt: 'Dec 03 · 18:10',
  },
  {
    id: 'AIQ-314',
    courseCode: 'CS-304',
    chapterTitle: 'Ch. IV · BCNF & Conflict Serializability',
    type: 'MCQ',
    prompt:
      'Given schedule S with precedence graph containing edge T2 → T1 and T1 → T3, which locking discipline guarantees view serializability?',
    modelSource: 'AI Draft · Syllabus Anchor §4.1',
    status: 'PENDING_REVIEW',
    createdAt: 'Dec 03 · 19:02',
  },
  {
    id: 'AIQ-298',
    courseCode: 'CS-202',
    chapterTitle: 'Ch. II · Generics & Wildcard Bounds',
    type: 'MCQ',
    prompt:
      'Why does Producer Extends, Consumer Super (PECS) restrict adding elements to List<? extends Number> at compile time?',
    modelSource: 'AI Draft · Syllabus Anchor §2.4',
    status: 'APPROVED',
    createdAt: 'Dec 02 · 11:45',
  },
];

export const ADMIN_ACTIVITY = [
  {
    time: '00:54',
    event: 'ACCOUNT_UNLOCKED',
    actor: 'Registrar Admin',
    detail: 'Unlocked USR-2310 after academic review clearance',
  },
  {
    time: '00:21',
    event: 'USER_CREATED',
    actor: 'Registrar Admin',
    detail: 'Issued single-use activation link for Rohan Deshmukh',
  },
  {
    time: 'Yesterday',
    event: 'CODING_SUBMISSION_VERIFIED',
    actor: 'Sandbox Worker #2',
    detail: 'Completed 184 Java 21 evaluations under strict seccomp profile',
  },
  {
    time: 'Yesterday',
    event: 'AI_DRAFT_GENERATED',
    actor: 'Curriculum Assistant',
    detail: 'Placed 2 unverified drafts into Faculty Chair review queue',
  },
];

export const COURSE_CHAPTERS: ChapterUnit[] = [
  {
    numeral: 'I',
    number: 1,
    title: 'Asymptotic Complexity & Recurrences',
    readingTime: '25 min folio',
    quizScore: '92%',
    quizPassed: true,
    codingScore: '100/100',
    codingPassed: true,
    state: 'COMPLETED',
  },
  {
    numeral: 'II',
    number: 2,
    title: 'Linear Collections & Amortized Stacks',
    readingTime: '30 min folio',
    quizScore: '85%',
    quizPassed: true,
    codingScore: '90/100',
    codingPassed: true,
    state: 'COMPLETED',
  },
  {
    numeral: 'III',
    number: 3,
    title: 'Balanced Search Trees & Rotations',
    readingTime: '40 min folio',
    quizScore: '88%',
    quizPassed: true,
    codingScore: 'Pending',
    codingPassed: false,
    state: 'CURRENT',
  },
  {
    numeral: 'IV',
    number: 4,
    title: 'Priority Queues & Binary Heaps',
    readingTime: '35 min folio',
    quizScore: null,
    quizPassed: false,
    codingScore: null,
    codingPassed: false,
    state: 'LOCKED',
  },
  {
    numeral: 'V',
    number: 5,
    title: 'Shortest Paths & Graph Traversals',
    readingTime: '45 min folio',
    quizScore: null,
    quizPassed: false,
    codingScore: null,
    codingPassed: false,
    state: 'LOCKED',
  },
];

export const STARTER_AVL_JAVA = `import java.util.*;

public class Main {
    static class Node {
        int key, height = 1;
        Node left, right;
        Node(int key) { this.key = key; }
    }

    static int height(Node n) {
        return n == null ? 0 : n.height;
    }

    static int balanceFactor(Node n) {
        return n == null ? 0 : height(n.left) - height(n.right);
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
        int bf = balanceFactor(node);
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
        StringBuilder out = new StringBuilder();
        preorder(root, out);
        System.out.println(out.toString().trim());
    }

    static void preorder(Node node, StringBuilder out) {
        if (node == null) return;
        out.append(node.key).append(' ');
        preorder(node.left, out);
        preorder(node.right, out);
    }
}`;