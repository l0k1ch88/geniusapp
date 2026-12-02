package app.versecards.beat

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal object Fft {
    /** Replaces the input with its complex spectrum, in bin order. */
    fun transform(real: DoubleArray, imaginary: DoubleArray) {
        val size = real.size
        require(isPowerOfTwo(size) && imaginary.size == size)

        // Bit-reversed input lets each stage combine adjacent subtransforms in place.
        var reversed = 0
        for (index in 1 until size) {
            var bit = size shr 1
            while (reversed and bit != 0) {
                reversed = reversed xor bit
                bit = bit shr 1
            }
            reversed = reversed xor bit
            if (index < reversed) {
                val savedReal = real[index]
                val savedImaginary = imaginary[index]
                real[index] = real[reversed]
                imaginary[index] = imaginary[reversed]
                real[reversed] = savedReal
                imaginary[reversed] = savedImaginary
            }
        }

        var half = 1
        while (half < size) {
            val stepReal = cos(PI / half)
            val stepImaginary = -sin(PI / half)
            for (start in 0 until size step 2 * half) {
                var rotationReal = 1.0
                var rotationImaginary = 0.0
                for (left in start until start + half) {
                    val right = left + half
                    val rotatedReal = real[right] * rotationReal - imaginary[right] * rotationImaginary
                    val rotatedImaginary = real[right] * rotationImaginary + imaginary[right] * rotationReal
                    real[right] = real[left] - rotatedReal
                    imaginary[right] = imaginary[left] - rotatedImaginary
                    real[left] += rotatedReal
                    imaginary[left] += rotatedImaginary

                    val nextReal = rotationReal * stepReal - rotationImaginary * stepImaginary
                    rotationImaginary = rotationReal * stepImaginary + rotationImaginary * stepReal
                    rotationReal = nextReal
                }
            }
            half *= 2
        }
    }

    fun isPowerOfTwo(size: Int): Boolean = size > 0 && size and (size - 1) == 0
}
