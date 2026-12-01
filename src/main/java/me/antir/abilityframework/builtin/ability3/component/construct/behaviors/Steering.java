package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import org.joml.Vector3d;

/** Turn-rate-clamped steering shared by the motion behaviors. Allocation-free. */
final class Steering
{
    private Steering() {
    }

    /** Rotates velocity toward the desired direction by at most maxRadians, keeping speed. */
    static void steer(Vector3d velocity, Vector3d desiredDir, double maxRadians)
    {
        steer(velocity, desiredDir.x, desiredDir.y, desiredDir.z, maxRadians);
    }

    /** Scalar form: the desired direction need not be normalized. */
    static void steer(Vector3d velocity, double desiredX, double desiredY, double desiredZ, double maxRadians)
    {
        double speed = velocity.length();
        double desiredLenSq = desiredX * desiredX + desiredY * desiredY + desiredZ * desiredZ;
        if (speed < 1.0e-9 || desiredLenSq < 1.0e-9) return;

        // Unit current and desired directions.
        double cx = velocity.x / speed;
        double cy = velocity.y / speed;
        double cz = velocity.z / speed;
        double invDesired = 1.0 / Math.sqrt(desiredLenSq);
        double dx = desiredX * invDesired;
        double dy = desiredY * invDesired;
        double dz = desiredZ * invDesired;

        double dot = cx * dx + cy * dy + cz * dz;
        double angle = Math.acos(Math.min(1.0, Math.max(-1.0, dot)));
        if (angle <= maxRadians || angle < 1.0e-6) {
            velocity.set(dx * speed, dy * speed, dz * speed);
            return;
        }

        // Rotation axis: current x desired (any perpendicular when anti-parallel).
        double ax = cy * dz - cz * dy;
        double ay = cz * dx - cx * dz;
        double az = cx * dy - cy * dx;
        double axisLenSq = ax * ax + ay * ay + az * az;
        if (axisLenSq < 1.0e-12) {
            ax = cy;
            ay = -cx;
            az = 0.0;
            axisLenSq = ax * ax + ay * ay;
            if (axisLenSq < 1.0e-12) {
                ax = 0.0;
                ay = 1.0;
                az = 0.0;
                axisLenSq = 1.0;
            }
        }
        double invAxis = 1.0 / Math.sqrt(axisLenSq);
        ax *= invAxis;
        ay *= invAxis;
        az *= invAxis;

        // Rodrigues: v' = v cos + (k x v) sin + k (k.v)(1 - cos), v = unit current.
        double cos = Math.cos(maxRadians);
        double sin = Math.sin(maxRadians);
        double kDotV = ax * cx + ay * cy + az * cz;
        double kxvX = ay * cz - az * cy;
        double kxvY = az * cx - ax * cz;
        double kxvZ = ax * cy - ay * cx;
        double rx = cx * cos + kxvX * sin + ax * kDotV * (1.0 - cos);
        double ry = cy * cos + kxvY * sin + ay * kDotV * (1.0 - cos);
        double rz = cz * cos + kxvZ * sin + az * kDotV * (1.0 - cos);
        double invLen = 1.0 / Math.sqrt(rx * rx + ry * ry + rz * rz);
        velocity.set(rx * invLen * speed, ry * invLen * speed, rz * invLen * speed);
    }
}
