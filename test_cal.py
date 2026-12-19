
import pytest
from cal import add, subtract, multiply, divide


def test_add():
    assert add(5, 3) == 8


def test_subtract():
    assert subtract(5, 3) == 2


def test_multiply():
    assert multiply(5, 3) == 15


def test_divide():
    assert divide(10, 2) == 5


def test_divide_by_zero():
    with pytest.raises(ValueError, match="Cannot divide by zero"):
        divide(10, 0)


def test_negative_numbers():
    assert add(-5, 3) == -2
    assert multiply(-5, 3) == -15


def test_decimal_numbers():
    assert divide(5, 2) == 2.5
