package dev.gesturefx.tracking;

/** MediaPipe face-mesh landmark indices. "R"/"L" are the subject's right/left; in a mirrored view R is on the image's left. */
public final class MeshIdx {
    private MeshIdx() {}

    public static final int[] FACE_OVAL = {10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379,
        378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109};
    public static final int[] LIPS = {61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291, 409, 270, 269, 267, 0, 37, 39, 40, 185};
    public static final int[] EYE_R = {33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246};
    public static final int[] EYE_L = {263, 249, 390, 373, 374, 380, 381, 382, 362, 398, 384, 385, 386, 387, 388, 466};
    public static final int[] BROW_R = {70, 63, 105, 66, 107};
    public static final int[] BROW_L = {300, 293, 334, 296, 336};
    public static final int[] NOSE = {168, 6, 197, 195, 5, 4};

    public static final int IRIS_R = 468, IRIS_L = 473; // centers; rings are +1..+4
    public static final int EYE_R_OUT = 33, EYE_R_IN = 133, EYE_R_TOP = 159, EYE_R_BOT = 145;
    public static final int EYE_L_OUT = 263, EYE_L_IN = 362, EYE_L_TOP = 386, EYE_L_BOT = 374;
    public static final int MOUTH_L = 61, MOUTH_R = 291, LIP_TOP = 13, LIP_BOT = 14;
    public static final int BROW_R_MID = 105, BROW_L_MID = 334;
    public static final int CHEEK_R = 234, CHEEK_L = 454, FOREHEAD = 10, CHIN = 152, NOSE_TIP = 1;
}
